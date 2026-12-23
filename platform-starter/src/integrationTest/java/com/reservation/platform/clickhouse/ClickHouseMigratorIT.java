package com.reservation.platform.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import com.reservation.platform.test.ReservationClickHouse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Okuma modelinin göçleri (ADR-0080), gerçek ClickHouse'ta ve şemanın sahibinin kimliğiyle. Her test boş bir sunucuyla
 * başlar: {@code reporting} veritabanı yönetici kimliğiyle silinir.
 */
class ClickHouseMigratorIT {

    static final String V1 = """
            -- Rezervasyonların son durumu
            CREATE TABLE IF NOT EXISTS booking_events (
                booking_id UUID,
                version UInt32,
                status LowCardinality(String)
            ) ENGINE = ReplacingMergeTree(version) ORDER BY booking_id;
            """;
    static final String V2 = """
            CREATE TABLE IF NOT EXISTS daily_revenue (day Date, amount Decimal(18, 2)) ENGINE = SummingMergeTree ORDER BY day;
            ALTER TABLE booking_events ADD COLUMN IF NOT EXISTS provider_id UUID;
            """;
    static final String V3 = """
            CREATE TABLE IF NOT EXISTS payment_events (payment_id UUID) ENGINE = MergeTree ORDER BY payment_id;
            """;

    @BeforeEach
    void startFromAnEmptyServer() throws SQLException {
        try (Connection connection = ReservationClickHouse.connectToServer(ReservationClickHouse.ADMIN);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + ReservationClickHouse.DATABASE + " SYNC");
        }
    }

    @Test
    void anEmptyServerGetsTheDatabaseAndEveryMigrationOnce() throws SQLException {
        ClickHouseMigrator migrator = migrator(v(1, V1), v(2, V2));

        assertThat(migrator.migrate()).isEqualTo(2);
        assertThat(migrator.migrate()).isZero();

        assertThat(columns("booking_events")).containsExactly("booking_id", "version", "status", "provider_id");
        assertThat(columns("daily_revenue")).containsExactly("day", "amount");
        assertThat(history()).containsExactly("1 started", "1 finished", "2 started", "2 finished");
    }

    /** DDL işlemsel değil: ilk ifade kaldı, ikincisi düştü. Düzeltilmiş göç baştan koşar, ilk ifade yeniden koşulabilir. */
    @Test
    void aMigrationInterruptedHalfwayRunsAgainFromTheStart() throws SQLException {
        String broken = """
                CREATE TABLE IF NOT EXISTS daily_revenue (day Date, amount Decimal(18, 2)) ENGINE = SummingMergeTree ORDER BY day;
                ALTER TABLE booking_event ADD COLUMN IF NOT EXISTS provider_id UUID;
                """;

        assertThatThrownBy(() -> migrator(v(1, V1), v(2, broken)).migrate())
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED);
                    assertThat(exception.args()).containsExactly("V2__step.sql");
                    assertThat(exception).cause().hasMessageContaining("UNKNOWN_TABLE");
                });
        assertThat(columns("daily_revenue")).containsExactly("day", "amount");
        assertThat(history()).containsExactly("1 started", "1 finished", "2 started");

        assertThat(migrator(v(1, V1), v(2, V2)).migrate()).isEqualTo(1);

        assertThat(columns("booking_events")).contains("provider_id");
        assertThat(history()).endsWith("2 started", "2 started", "2 finished");
    }

    @Test
    void anAppliedMigrationThatChangedStopsTheStart() {
        migrator(v(1, V1), v(2, V2)).migrate();

        assertInvalid(migrator(v(1, "-- yeni yorum\n" + V1), v(2, V2)), "V1__step.sql", "applied migration changed");
    }

    @Test
    void anAppliedMigrationThatWasDeletedStopsTheStart() {
        migrator(v(1, V1), v(2, V2)).migrate();

        assertInvalid(migrator(v(1, V1)), "V2", "applied migration is missing");
    }

    @Test
    void aNewMigrationOlderThanAnAppliedOneStopsTheStart() {
        migrator(v(1, V1), v(3, V3)).migrate();

        assertInvalid(migrator(v(1, V1), v(2, V2), v(3, V3)), "V2__step.sql", "older than applied V3");
    }

    /** Kilit yok: iki kopya aynı göçleri aynı anda koşar; ifadeler yeniden koşulabilir, ikisi de açılır. */
    @Test
    void twoCopiesStartingTogetherBothSucceed() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> runs = new ArrayList<>();
        try (ExecutorService copies = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int copy = 0; copy < 2; copy++) {
                runs.add(copies.submit(() -> {
                    start.await();
                    return migrator(v(1, V1), v(2, V2), v(3, V3)).migrate();
                }));
            }
            start.countDown();
            for (Future<Integer> run : runs) {
                assertThat(run.get()).isBetween(0, 3);
            }
        }

        assertThat(columns("booking_events")).contains("provider_id");
        assertThat(columns("payment_events")).containsExactly("payment_id");
        assertThat(migrator(v(1, V1), v(2, V2), v(3, V3)).migrate()).isZero();
    }

    /** Göçler şemanın sahibinin yetkisiyle koşar (ADR-0079): başka veritabanı açamaz. */
    @Test
    void migrationsRunWithTheOwnersRightsOnly() {
        assertThatThrownBy(() -> migrator(v(1, "CREATE DATABASE IF NOT EXISTS elsewhere;"))
                        .migrate())
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED);
                    assertThat(exception).cause().hasMessageContaining("ACCESS_DENIED");
                });
    }

    @Test
    void theApplicationAppliesTheMigrationsOfItsLocationOnStart() {
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ClickHouseMigrator.class);
                    assertThat(columns("sample")).containsExactly("id");
                });
    }

    /** Servisin DataSource'u okuyucu (ADR-0081): göçlerden sonra açılır, okur, yazamaz. */
    @Test
    void theServicesDataSourceIsTheReaderAndOpensAfterTheMigrations() {
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample",
                        "reservation.clickhouse.reader.password="
                                + ReservationClickHouse.password(ReservationClickHouse.READER))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DataSource.class);
                    JdbcClient reader = JdbcClient.create(context.getBean(DataSource.class));

                    assertThat(reader.sql("SELECT count() FROM sample")
                                    .query(Long.class)
                                    .single())
                            .isZero();
                    assertThat(reader.sql("SELECT currentUser()")
                                    .query(String.class)
                                    .single())
                            .isEqualTo(ReservationClickHouse.READER);
                    assertThatThrownBy(() ->
                                    reader.sql("INSERT INTO sample VALUES (1)").update())
                            .hasMessageContaining("ACCESS_DENIED");
                });
    }

    /**
     * Yanıt gelmeyen yazma sınırsız beklemez: bağlantının ağ süresi {@code write-timeout}'tan. Sürücünün
     * {@code socket_timeout}'u tek bağlantıda geçerdi, havuz onu sıfırlar; test havuzun verdiği bağlantıyla.
     */
    @Test
    void theIngestPoolGivesUpOnAnAnswerThatDoesNotCome() {
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample",
                        "reservation.clickhouse.ingest.enabled=true",
                        "reservation.clickhouse.ingest.write-timeout=1s",
                        "reservation.clickhouse.ingest.password="
                                + ReservationClickHouse.password(ReservationClickHouse.INGEST))
                .run(context -> {
                    JdbcClient ingest = JdbcClient.create(
                            context.getBean(ClickHouseIngest.class).dataSource());
                    Instant started = Instant.now();

                    assertThatThrownBy(() -> ingest.sql("SELECT sleep(2)")
                                    .query(Long.class)
                                    .single())
                            .hasStackTraceContaining("timed out");
                    assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofSeconds(2));
                });
    }

    /** Yanıt gelmeyen okuma da sınırsız beklemez (ADR-0085): okuyucunun havuzu her bağlantıya {@code query-timeout}. */
    @Test
    void theReaderPoolGivesUpOnAnAnswerThatDoesNotCome() {
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample",
                        "reservation.clickhouse.reader.query-timeout=1s",
                        "reservation.clickhouse.reader.password="
                                + ReservationClickHouse.password(ReservationClickHouse.READER))
                .run(context -> {
                    JdbcClient reader = JdbcClient.create(context.getBean(DataSource.class));
                    Instant started = Instant.now();

                    assertThatThrownBy(() -> reader.sql("SELECT sleep(2)")
                                    .query(Long.class)
                                    .single())
                            .hasStackTraceContaining("timed out");
                    assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofSeconds(2));
                });
    }

    /**
     * Ulaşılamayan ClickHouse (ADR-0085): ilk okumalar {@code PLT-API-0001}, beşinci düşüşte devre açılır, sonraki okuma
     * denenmeden {@code PLT-API-0004} ve {@code Retry-After}. Sorgunun kendi hatası devreyi açmaz.
     */
    @Test
    void theReadsCircuitOpensWhenClickHouseCannotBeReached() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ReservationResilienceAutoConfiguration.class, ReservationClickHouseAutoConfiguration.class))
                .withPropertyValues(
                        "reservation.clickhouse.url=jdbc:clickhouse:http://localhost:1",
                        "reservation.clickhouse.migrations.enabled=false",
                        "reservation.clickhouse.reader.query-timeout=1s")
                .run(context -> {
                    ClickHouseReads reads = context.getBean(ClickHouseReads.class);
                    JdbcClient reader = JdbcClient.create(context.getBean(DataSource.class));
                    for (int call = 0; call < 5; call++) {
                        assertThatThrownBy(() -> reads.read(() ->
                                        reader.sql("SELECT 1").query(Long.class).single()))
                                .isInstanceOfSatisfying(
                                        ApiCallException.class,
                                        failure -> assertThat(failure.code())
                                                .isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE));
                    }
                    assertThat(reads.circuit().state()).isEqualTo("open");
                    assertThatThrownBy(() -> reads.read(() -> 1))
                            .isInstanceOfSatisfying(ApiCallException.class, open -> {
                                assertThat(open.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE);
                                assertThat(open.retryAfter()).isEqualTo(Duration.ofSeconds(10));
                            });
                });
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample",
                        "reservation.clickhouse.reader.password="
                                + ReservationClickHouse.password(ReservationClickHouse.READER))
                .run(context -> {
                    ClickHouseReads reads = context.getBean(ClickHouseReads.class);
                    JdbcClient reader = JdbcClient.create(context.getBean(DataSource.class));
                    for (int call = 0; call < 10; call++) {
                        assertThatThrownBy(() -> reads.read(() -> reader.sql("SELECT nonsense FROM sample")
                                        .query(Long.class)
                                        .single()))
                                .isNotInstanceOf(ApiCallException.class);
                    }
                    assertThat(reads.circuit().state()).isEqualTo("closed");
                });
    }

    /**
     * Yazar (ADR-0082) yalnızca açan serviste; göçlerden sonra açılır, yazar, okuyamaz. Servisin DataSource'u yine
     * okuyucu.
     */
    @Test
    void theIngestPoolWritesButCannotRead() {
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample",
                        "reservation.clickhouse.reader.password="
                                + ReservationClickHouse.password(ReservationClickHouse.READER),
                        "reservation.clickhouse.ingest.enabled=true",
                        "reservation.clickhouse.ingest.password="
                                + ReservationClickHouse.password(ReservationClickHouse.INGEST))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DataSource.class);
                    JdbcClient ingest = JdbcClient.create(
                            context.getBean(ClickHouseIngest.class).dataSource());
                    JdbcClient reader = JdbcClient.create(context.getBean(DataSource.class));

                    assertThat(ingest.sql("INSERT INTO sample VALUES (1)").update())
                            .isEqualTo(1);
                    assertThat(ingest.sql("SELECT currentUser()")
                                    .query(String.class)
                                    .single())
                            .isEqualTo(ReservationClickHouse.INGEST);
                    assertThatThrownBy(() -> ingest.sql("SELECT count() FROM sample")
                                    .query(Long.class)
                                    .single())
                            .hasMessageContaining("ACCESS_DENIED");
                    assertThat(reader.sql("SELECT count() FROM sample")
                                    .query(Long.class)
                                    .single())
                            .isEqualTo(1);
                });
        contextRunner()
                .withPropertyValues(
                        "reservation.clickhouse.migrations.location=classpath*:clickhouse-migrations/sample")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ClickHouseIngest.class));
    }

    @Test
    void withoutAnAddressThereIsNoMigrator() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReservationClickHouseAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ClickHouseMigrator.class));
    }

    @Test
    void migrationsCanBeTurnedOff() {
        contextRunner()
                .withPropertyValues("reservation.clickhouse.migrations.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ClickHouseMigrator.class));
    }

    private static ApplicationContextRunner contextRunner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ReservationResilienceAutoConfiguration.class, ReservationClickHouseAutoConfiguration.class))
                .withPropertyValues(
                        "reservation.clickhouse.url=" + ReservationClickHouse.serverUrl(),
                        "reservation.clickhouse.owner.password="
                                + ReservationClickHouse.password(ReservationClickHouse.OWNER));
    }

    private static ClickHouseMigrator migrator(ClickHouseMigration... migrations) {
        return new ClickHouseMigrator(
                new ClickHouseProperties(
                        ReservationClickHouse.serverUrl(),
                        ReservationClickHouse.DATABASE,
                        new ClickHouseProperties.Owner(
                                ReservationClickHouse.OWNER,
                                ReservationClickHouse.password(ReservationClickHouse.OWNER)),
                        new ClickHouseProperties.Reader(
                                ReservationClickHouse.READER,
                                ReservationClickHouse.password(ReservationClickHouse.READER),
                                1,
                                Duration.ofSeconds(15),
                                CircuitBreakerSettings.defaults()),
                        new ClickHouseProperties.Ingest(
                                false, ReservationClickHouse.INGEST, null, 1, Duration.ofSeconds(30)),
                        new ClickHouseProperties.Migrations(true, "unused")),
                List.of(migrations));
    }

    private static ClickHouseMigration v(int version, String content) {
        return ClickHouseMigration.parse("V" + version + "__step.sql", content);
    }

    private static void assertInvalid(ClickHouseMigrator migrator, String file, String reason) {
        assertThatThrownBy(migrator::migrate).isInstanceOfSatisfying(SystemException.class, exception -> {
            assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CLICKHOUSE_MIGRATION_INVALID);
            assertThat(exception.args()).containsExactly(file, reason);
        });
    }

    private static List<String> columns(String table) throws SQLException {
        return query("SELECT name FROM system.columns WHERE database = '" + ReservationClickHouse.DATABASE
                + "' AND table = '" + table + "' ORDER BY position");
    }

    private static List<String> history() throws SQLException {
        return query("SELECT concat(toString(version), ' ', toString(state)) FROM " + ReservationClickHouse.DATABASE
                + "." + ClickHouseMigrator.HISTORY + " ORDER BY version, at, state");
    }

    private static List<String> query(String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = ReservationClickHouse.connectToServer(ReservationClickHouse.ADMIN);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) {
                rows.add(result.getString(1));
            }
        }
        return rows;
    }
}
