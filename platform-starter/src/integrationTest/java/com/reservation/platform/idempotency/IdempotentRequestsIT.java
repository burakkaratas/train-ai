package com.reservation.platform.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import com.reservation.platform.test.ReservationPostgres;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tekrarlanabilir istekler (ADR-0047) gerçek PostgreSQL'de, Spring olmadan. Tabloyu platformun migration dosyası
 * şemanın sahibiyle açar; {@link IdempotentRequests} servisteki gibi uygulamanın rolüyle yazar (varsayılan yetkiler,
 * ADR-0023). Servisteki kullanımı (bean, Quartz işi) servislerin {@code IdempotentRequestsIT}'si denetler; burada
 * sınıfın kendi kuralları.
 */
class IdempotentRequestsIT {

    private static final String SCHEMA = "payment";

    private static final String MIGRATION =
            "/com/reservation/platform/persistence/migration/V2__create_idempotent_request.sql";

    /** Testin isteği. */
    record Request(String name, int amount) {}

    /** Testin sonucu: oluşturulan kaynağın kimliği. */
    record Result(UUID id) {}

    private final PGSimpleDataSource owner = dataSource(SCHEMA + "_owner", ReservationPostgres.ownerPassword(SCHEMA));
    private final JdbcClient jdbc = JdbcClient.create(dataSource(SCHEMA, ReservationPostgres.password(SCHEMA)));
    private final IdempotentRequests requests =
            new IdempotentRequests(jdbc, JsonMapper.builder().build(), Duration.ofHours(24));
    private final String scope = "test:" + UUID.randomUUID();
    private final AtomicInteger runs = new AtomicInteger();

    @BeforeEach
    void createTheTable() throws SQLException, IOException {
        try (InputStream migration = Objects.requireNonNull(getClass().getResourceAsStream(MIGRATION))) {
            execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @AfterEach
    void dropTheTable() throws SQLException {
        execute("drop table idempotent_request");
    }

    @Test
    void theSameKeyRepeatsTheStoredResult() {
        Outcome<Result> first = run("k1", new Request("a", 1));
        Outcome<Result> second = run("k1", new Request("a", 1));

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.value()).isEqualTo(first.value());
        assertThat(runs).hasValue(1);
        assertThat(state("k1")).isEqualTo("COMPLETED");
    }

    @Test
    void anotherKeyOrScopeIsAnotherRequest() {
        Outcome<Result> first = run("k1", new Request("a", 1));
        Outcome<Result> otherKey = run("k2", new Request("a", 1));
        Outcome<Result> otherScope =
                requests.run(scope + ":other", new IdempotencyKey("k1"), new Request("a", 1), Result.class, this::work);

        assertThat(otherKey.replayed()).isFalse();
        assertThat(otherScope.replayed()).isFalse();
        assertThat(otherKey.value()).isNotEqualTo(first.value());
        assertThat(otherScope.value()).isNotEqualTo(first.value());
        assertThat(runs).hasValue(3);
    }

    /** Aynı anahtar başka bir gövdeyle: 422, iş yeniden yapılmaz. */
    @Test
    void theSameKeyWithAnotherBodyIsRejected() {
        run("k1", new Request("a", 1));

        assertThatThrownBy(() -> run("k1", new Request("a", 2)))
                .isInstanceOfSatisfying(BusinessException.class, rejected -> {
                    assertThat(rejected.reason()).isEqualTo(Reason.RULE_VIOLATION);
                    assertThat(rejected.code()).isEqualTo(PlatformErrorCodes.IDEMPOTENCY_KEY_REUSED);
                });
        assertThat(runs).hasValue(1);
    }

    /** Hata saklanmaz: satır silinir, aynı anahtarla yeniden denemek işi yeniden çalıştırır. */
    @Test
    void aFailedRequestLeavesNoTraceAndCanBeRetried() {
        assertThatThrownBy(
                        () -> requests.run(scope, new IdempotencyKey("k1"), new Request("a", 1), Result.class, () -> {
                            runs.incrementAndGet();
                            throw new IllegalStateException("geçici");
                        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("geçici");
        assertThat(rows()).isZero();

        Outcome<Result> retry = run("k1", new Request("a", 1));

        assertThat(retry.replayed()).isFalse();
        assertThat(runs).hasValue(2);
    }

    /** İlk istek sürerken aynı anahtarla gelen istek işi yapmaz: 409. İlk istek bitince sonucu tekrarlanır. */
    @Test
    void aRequestStillInProgressIsAConflict() {
        AtomicReference<Throwable> second = new AtomicReference<>();

        Outcome<Result> first = requests.run(scope, new IdempotencyKey("k1"), new Request("a", 1), Result.class, () -> {
            assertThat(state("k1")).isEqualTo("IN_PROGRESS");
            try {
                run("k1", new Request("a", 1));
            } catch (BusinessException conflict) {
                second.set(conflict);
            }
            return work();
        });

        assertThat(second.get()).isInstanceOfSatisfying(BusinessException.class, conflict -> {
            assertThat(conflict.reason()).isEqualTo(Reason.CONFLICT);
            assertThat(conflict.code()).isEqualTo(PlatformErrorCodes.IDEMPOTENT_REQUEST_IN_PROGRESS);
        });
        assertThat(run("k1", new Request("a", 1)).value()).isEqualTo(first.value());
        assertThat(runs).hasValue(1);
    }

    /** Süresi geçen satır yokmuş gibi sayılır: aynı anahtar, başka bir gövdeyle bile, yeni bir istektir. */
    @Test
    void anExpiredKeyIsForgotten() {
        Outcome<Result> first = run("k1", new Request("a", 1));
        age("k1", Duration.ofHours(25));

        Outcome<Result> later = run("k1", new Request("b", 2));

        assertThat(later.replayed()).isFalse();
        assertThat(later.value()).isNotEqualTo(first.value());
        assertThat(rows()).isOne();
    }

    /** Temizlik (ADR-0044): süresi geçen satır silinir, süresi geçmeyen kalır; silinecek bir şey yoksa sıfır. */
    @Test
    void thePurgeDeletesOnlyExpiredRows() {
        run("fresh", new Request("a", 1));
        run("old", new Request("a", 1));
        age("old", Duration.ofHours(25));

        assertThat(requests.purge()).isOne();
        assertThat(requests.purge()).isZero();
        assertThat(state("fresh")).isEqualTo("COMPLETED");
        assertThat(rows()).isOne();
    }

    private Result work() {
        runs.incrementAndGet();
        return new Result(UUID.randomUUID());
    }

    private Outcome<Result> run(String key, Request request) {
        return requests.run(scope, new IdempotencyKey(key), request, Result.class, this::work);
    }

    private String state(String key) {
        return jdbc.sql("select state from idempotent_request where scope = ? and idempotency_key = ?")
                .params(scope, key)
                .query(String.class)
                .single();
    }

    private int rows() {
        return jdbc.sql("select count(*) from idempotent_request where scope = ?")
                .param(scope)
                .query(Integer.class)
                .single();
    }

    private void age(String key, Duration age) {
        jdbc.sql("""
                        update idempotent_request set created_at = now() - make_interval(secs => ?)
                         where scope = ? and idempotency_key = ?""").params(age.toSeconds(), scope, key).update();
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
}
