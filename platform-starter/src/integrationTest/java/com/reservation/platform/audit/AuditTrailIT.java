package com.reservation.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import com.reservation.platform.json.ReservationJson;
import com.reservation.platform.test.ReservationPostgres;
import com.reservation.platform.tracing.TraceMdcContextStorageInstaller;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Scope;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.aop.Advisor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Denetim kaydı (ADR-0088) gerçek PostgreSQL'de, Spring bağlamı olmadan: platformun advisor'ı ve Spring'in
 * transaction katmanı bir use case'i servisteki sırayla sarar. Tabloyu platformun migration dosyası şemanın sahibiyle
 * açar; use case ve denetim satırı uygulamanın rolüyle yazar.
 */
class AuditTrailIT {

    private static final String SCHEMA = "saga";

    private static final String MIGRATION =
            "/com/reservation/platform/persistence/migration/V5__create_audit_event.sql";

    private static final String WITHOUT_EMAIL =
            "/com/reservation/platform/persistence/migration/V6__audit_actor_without_email.sql";

    private static final UUID ADA = UUID.fromString("0193f000-0000-7000-8000-00000000000a");

    private final PGSimpleDataSource owner = dataSource(SCHEMA + "_owner", ReservationPostgres.ownerPassword(SCHEMA));
    private final PGSimpleDataSource application = dataSource(SCHEMA, ReservationPostgres.password(SCHEMA));
    private final JdbcClient asOwner = JdbcClient.create(owner);
    private final JdbcClient asApplication = JdbcClient.create(application);
    private final Commands commands = audited(new Things(asApplication));

    /**
     * İz kimliğini MDC'ye taşıyan saklayıcı, uygulamanın açılışta yaptığı gibi: JVM'de bağlamın ilk kullanımından önce
     * takılmalı. Bu sınıf önce koşup {@code makeCurrent} çağırırsa aynı JVM'deki Spring testlerinin loglarında
     * {@code trace.id} kalmaz ({@code OutboxRelayIT}'teki gibi).
     */
    @BeforeAll
    static void installWhatTheApplicationInstalls() {
        TraceMdcContextStorageInstaller.install();
    }

    @BeforeEach
    void createTheTables() throws SQLException, IOException {
        migrate(MIGRATION);
        execute("create table audit_it_thing (id int primary key)");
        signIn(List.of("PROVIDER"));
    }

    private void migrate(String script) throws SQLException, IOException {
        try (InputStream migration = Objects.requireNonNull(getClass().getResourceAsStream(script))) {
            execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("${application_role}", SCHEMA));
        }
    }

    @AfterEach
    void dropTheTables() throws SQLException {
        SecurityContextHolder.clearContext();
        execute("drop table audit_it_thing; drop table audit_event; drop function audit_event_append_only()");
    }

    /** Başarılı işlem: iş ve kayıt aynı transaction'da; kim, ne, neye, önce/sonra. */
    @Test
    void aSuccessfulCommandLeavesOneRecordWithTheChange() {
        assertThat(commands.create(1)).isEqualTo(1);

        assertThat(things()).containsExactly(1);
        assertThat(records()).singleElement().satisfies(row -> {
            assertThat(row.get("actor_id")).isEqualTo(ADA);
            assertThat(row.get("actor_name")).isEqualTo("ada");
            assertThat(row.get("actor_roles")).isEqualTo("PROVIDER");
            assertThat(row.get("action")).isEqualTo("thing.create");
            assertThat(row.get("target_type")).isEqualTo("thing");
            assertThat(row.get("target_id")).isEqualTo("1");
            assertThat(row.get("outcome")).isEqualTo("success");
            assertThat(row.get("error_code")).isNull();
            assertThat(row.get("before_state")).isNull();
            assertThat(row.get("after_state")).isEqualTo("{\"id\": 1, \"name\": \"one\"}");
        });
    }

    /** Kuralın reddi: iş geri alınır, deneme ayrı transaction'da {@code failure}; önce/sonra yok. */
    @Test
    void aRejectedCommandIsRolledBackAndRecordedAsAFailure() {
        assertThatThrownBy(() -> commands.reject(2)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> commands.invalid(3)).isInstanceOf(ValidationException.class);

        assertThat(things()).isEmpty();
        assertThat(records())
                .extracting(row -> row.get("action") + "|" + row.get("target_id") + "|" + row.get("outcome") + "|"
                        + row.get("error_code") + "|" + row.get("after_state"))
                .containsExactly(
                        "thing.reject|2|failure|TST-BUS-0001|null", "thing.invalid|3|failure|TST-VAL-0001|null");
    }

    /** Teknik hata: iş olmadı, kayıt da yok; izi log ve trace'te. */
    @Test
    void aTechnicalFailureLeavesNoRecord() {
        assertThatThrownBy(() -> commands.crash(4)).isInstanceOf(SystemException.class);

        assertThat(things()).isEmpty();
        assertThat(records()).isEmpty();
    }

    /** Eşzamanlı değişiklik reddedilen bir denemedir: 409'a çevrilir ({@code PLT-BUS-0003}) ve kayıt bırakır. */
    @Test
    void aConcurrentModificationIsTranslatedAndRecorded() {
        assertThatThrownBy(() -> commands.collide(5))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        conflict -> assertThat(conflict.code()).isEqualTo("PLT-BUS-0003"));

        assertThat(things()).isEmpty();
        assertThat(records()).extracting(row -> row.get("error_code")).containsExactly("PLT-BUS-0003");
    }

    /** Kayıt yazılamazsa iş de olmaz: kaydı aynı transaction'da yazmanın anlamı bu. */
    @Test
    void whenTheRecordCannotBeWrittenTheCommandIsRolledBack() {
        assertThatThrownBy(() -> commands.unrecordable(6)).isInstanceOf(DataAccessException.class);

        assertThat(things()).isEmpty();
        assertThat(records()).isEmpty();
    }

    /** Servis hesabı ve kullanıcısız çağrı (zamanlanmış iş, Kafka): use case çalışır, kayıt yok. */
    @Test
    void serviceAccountsAndCallsWithoutAUserAreNotRecorded() {
        signIn(List.of("SERVICE"));
        commands.create(7);
        SecurityContextHolder.clearContext();
        commands.create(8);

        assertThat(things()).containsExactly(7, 8);
        assertThat(records()).isEmpty();
    }

    /** {@link Audited} olmayan metot sarılmaz. */
    @Test
    void aMethodWithoutTheAnnotationIsNotRecorded() {
        commands.untracked(9);

        assertThat(things()).containsExactly(9);
        assertThat(records()).isEmpty();
    }

    /** Kayıttan trace'e: isteğin izi satırda. */
    @Test
    void theRecordCarriesTheTraceId() {
        String traceId = "0af7651916cd43dd8448eb211c80319c";
        SpanContext context =
                SpanContext.create(traceId, "b7ad6b7169203331", TraceFlags.getSampled(), TraceState.getDefault());
        try (Scope _ = Span.wrap(context).makeCurrent()) {
            commands.create(10);
        }

        assertThat(records()).extracting(row -> row.get("trace_id")).containsExactly(traceId);
    }

    /** Yalnızca ekleme: uygulamanın rolünün yetkisi yok, şemanın sahibi tetikleyiciye takılır. */
    @Test
    void recordsCannotBeChangedOrRemoved() {
        commands.create(11);

        for (String sql : List.of(
                "update audit_event set action = 'thing.forged'", "delete from audit_event", "truncate audit_event")) {
            assertThatThrownBy(() -> asApplication.sql(sql).update())
                    .as(sql)
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> asOwner.sql(sql).update())
                    .as(sql)
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("audit_event is append-only");
        }
        assertThat(records()).extracting(row -> row.get("action")).containsExactly("thing.create");
    }

    /** Kendi kaydolan kullanıcının adı e-postasıdır: silinemeyen satıra adres değil kimliği yazılır (ADR-0108). */
    @Test
    void anEmailUsernameIsRecordedAsTheId() {
        signIn("deniz@example.test", List.of("PROVIDER"));

        commands.create(12);

        assertThat(records())
                .singleElement()
                .satisfies(row -> assertThat(row.get("actor_name")).isEqualTo(ADA.toString()));
    }

    /** V6 (ADR-0108): eski satırdaki adres kimliğe döner, öbür satırlar aynı kalır; tablo yine değiştirilemez. */
    @Test
    void oldEmailNamesAreReplacedAndTheTableStaysAppendOnly() throws SQLException, IOException {
        commands.create(13);
        execute("insert into audit_event (actor_id, actor_name, actor_roles, action, target_type, outcome)"
                + " values ('" + ADA + "', 'deniz@example.test', 'PROVIDER', 'thing.create', 'thing', 'success')");

        migrate(WITHOUT_EMAIL);

        assertThat(records()).extracting(row -> row.get("actor_name")).containsExactly("ada", ADA.toString());
        assertThatThrownBy(() ->
                        asOwner.sql("update audit_event set actor_name = 'x'").update())
                .hasMessageContaining("audit_event is append-only");
    }

    private List<@Nullable Integer> things() {
        return asOwner.sql("select id from audit_it_thing order by id")
                .query(Integer.class)
                .list();
    }

    private List<Map<String, @Nullable Object>> records() {
        return asOwner.sql("""
                        select actor_id, actor_name, actor_roles, action, target_type, target_id, outcome, error_code,
                               before_state::text as before_state, after_state::text as after_state, trace_id
                        from audit_event order by id""").query().listOfRows();
    }

    private static void signIn(List<String> roles) {
        signIn("ada", roles);
    }

    private static void signIn(String username, List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(ADA.toString())
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", roles))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    /** Servisteki sıra: önce denetim (transaction'ı açar), sonra use case'in transaction katmanı (katılır). */
    private Commands audited(Things things) {
        PlatformTransactionManager transactions = new DataSourceTransactionManager(application);
        var beans = new StaticListableBeanFactory(Map.of(
                "transactions", transactions,
                "jdbc", asApplication,
                "json", ReservationJson.configure(JsonMapper.builder()).build()));
        Advisor audit = ReservationAuditAutoConfiguration.reservationAudit(
                beans.getBeanProvider(PlatformTransactionManager.class),
                beans.getBeanProvider(JdbcClient.class),
                beans.getBeanProvider(JsonMapper.class));
        var proxy = new ProxyFactory(things);
        proxy.addAdvisor(audit);
        proxy.addAdvice(new TransactionInterceptor(
                (TransactionManager) transactions, new AnnotationTransactionAttributeSource()));
        return (Commands) proxy.getProxy();
    }

    private static PGSimpleDataSource dataSource(String user, String password) {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(ReservationPostgres.jdbcUrl());
        dataSource.setUser(user);
        dataSource.setPassword(password);
        return dataSource;
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = owner.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Giriş portu: anotasyon arayüzde, servisteki gibi ({@code EventCommands}). */
    interface Commands {

        @Audited(action = "thing.create", target = "thing")
        int create(int id);

        @Audited(action = "thing.reject", target = "thing")
        void reject(int id);

        @Audited(action = "thing.invalid", target = "thing")
        void invalid(int id);

        @Audited(action = "thing.crash", target = "thing")
        void crash(int id);

        @Audited(action = "thing.collide", target = "thing")
        void collide(int id);

        /** Eylem sütuna sığmaz (100 karakter): kayıt yazılamaz. */
        @Audited(
                action = "thing.unrecordable-unrecordable-unrecordable-unrecordable-unrecordable-unrecordable-"
                        + "unrecordable-unrecordable",
                target = "thing")
        void unrecordable(int id);

        void untracked(int id);
    }

    /** Use case: kendi transaction tanımı var, işi yazar, sonra kural çiğnenirse reddeder. */
    @Transactional
    static class Things implements Commands {

        private final JdbcClient jdbc;

        Things(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public int create(int id) {
            write(id);
            AuditTrail.changed(null, new Thing(id, "one"));
            return id;
        }

        @Override
        public void reject(int id) {
            write(id);
            throw new BusinessException(Reason.CONFLICT, "TST-BUS-0001");
        }

        @Override
        public void invalid(int id) {
            write(id);
            throw new ValidationException("TST-VAL-0001");
        }

        @Override
        public void crash(int id) {
            write(id);
            throw new SystemException("TST-SYS-0001", null);
        }

        @Override
        public void collide(int id) {
            write(id);
            throw new OptimisticLockingFailureException("row changed");
        }

        @Override
        public void unrecordable(int id) {
            write(id);
        }

        @Override
        public void untracked(int id) {
            write(id);
        }

        private void write(int id) {
            AuditTrail.target(id);
            jdbc.sql("insert into audit_it_thing (id) values (:id)")
                    .param("id", id)
                    .update();
        }
    }

    record Thing(int id, String name) {}
}
