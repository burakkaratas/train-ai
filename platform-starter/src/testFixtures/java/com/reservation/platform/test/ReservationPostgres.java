package com.reservation.platform.test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Testler için gerçek bir PostgreSQL (Testcontainers), yereldekiyle aynı hazırlıkla: docker compose'un çalıştırdığı
 * betik ({@code infra/postgres/init/10-service-schemas.sh}) container'ın ilk açılışında burada da çalışır. Testteki roller,
 * şemalar ve yetkiler yereldekiyle birebir aynıdır.
 *
 * <p>Servis testlerinin bunu çağırması gerekmez: {@code reservation.persistence.schema} ayarlı her Spring Boot testine
 * {@link ReservationPostgresContextCustomizerFactory} kendiliğinden bağlar.
 *
 * <p>Container JVM başına bir kez ve ilk kullanımda başlar (holder idiom); aynı test çalıştırmasındaki tüm test sınıfları
 * onu paylaşır. Testler bitince Testcontainers'ın Ryuk container'ı onu siler.
 */
public final class ReservationPostgres {

    /** infra/compose.yaml'daki imajla aynı tutulmalı: test ile yerel ortam aynı PostgreSQL sürümünü kullanır. */
    public static final String IMAGE = "postgres:18.7";

    public static final String DATABASE = "reservation";

    private ReservationPostgres() {}

    private static final class Holder {
        private static final PostgreSQLContainer CONTAINER = start();

        private static PostgreSQLContainer start() {
            // try-with-resources değil: container test JVM'i boyunca açık kalmalı, Ryuk kapatır.
            @SuppressWarnings("resource")
            PostgreSQLContainer container = new PostgreSQLContainer(IMAGE)
                    .withDatabaseName(DATABASE)
                    // Hazırlık betiği compose'daki gibi yönetici olarak, veritabanı ilk açılırken çalışır.
                    .withCopyFileToContainer(
                            MountableFile.forClasspathResource("postgres/init/10-service-schemas.sh", 0755),
                            "/docker-entrypoint-initdb.d/10-service-schemas.sh")
                    // Sunucu ayarları compose'daki gibi (ADR-0052); hazırlık betiğinin kurduğu pg_stat_statements
                    // yüklenmiş kütüphane ister. withCommand Testcontainers'ın varsayılanının (fsync=off: test
                    // verisi diske yazılmayı beklemez) yerine geçer, o yüzden o da burada.
                    .withCommand(
                            "postgres",
                            "-c",
                            "fsync=off",
                            "-c",
                            "shared_preload_libraries=pg_stat_statements,auto_explain",
                            "-c",
                            "auto_explain.log_min_duration=250ms");
            container.start();
            return container;
        }
    }

    /** {@code jdbc:postgresql://localhost:<rastgele port>/reservation}. */
    public static String jdbcUrl() {
        return Holder.CONTAINER.getJdbcUrl();
    }

    /** Uygulamanın rolünün parolası: hazırlık betiğinin yerel varsayılanı, rolün (şemanın) adı. */
    public static String password(String schema) {
        return schema;
    }

    /** Şemanın sahibinin (Flyway) parolası: yerel varsayılan, sahip rolünün adı ({@code inventory_owner}). */
    public static String ownerPassword(String schema) {
        return schema + "_owner";
    }

    /**
     * Tablonun istatistiklerini günceller ({@code ANALYZE}); sorgu planlayıcısı onlarla karar verir ({@link QueryPlan}).
     * Şemanın sahibiyle ve ayrı bir bağlantıyla: uygulamanın rolünün buna yetkisi yok (ADR-0023). Sahip yalnızca
     * işlenmiş (commit edilmiş) satırları görür; geri alınacak bir test işleminin satırları sayılmaz.
     */
    public static void analyze(String schema, String table) {
        try (Connection connection = DriverManager.getConnection(jdbcUrl(), schema + "_owner", ownerPassword(schema));
                Statement statement = connection.createStatement()) {
            statement.execute("analyze " + schema + "." + table);
        } catch (SQLException exception) {
            throw new IllegalStateException("analyze " + schema + "." + table, exception);
        }
    }
}
