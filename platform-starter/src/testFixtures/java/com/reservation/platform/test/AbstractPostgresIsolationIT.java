package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Servisin veritabanı sınırı (ADR-0022, ADR-0023). Veritabanı olan her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class PostgresIsolationIT extends AbstractPostgresIsolationIT {}
 * }</pre>
 *
 * <ul>
 *   <li>Uygulama kendi rolüyle ({@code inventory}) ve kendi şemasında çalışır; migration edilmiş tablolarda yalnızca veri
 *       okur ve yazar, şemayı değiştiremez.
 *   <li>Tabloların hepsini Flyway şemanın sahibiyle ({@code inventory_owner}) açmıştır; migration geçmişini uygulama
 *       değiştiremez.
 *   <li>Başka servisin şemasına ve public'e erişilemez.
 * </ul>
 *
 * <p>Bağlantı uygulamanın kendi ayarlarıyla açılır (platform-starter varsayılanları); testteki tek fark adres:
 * {@link ReservationPostgres}.
 */
@SpringBootTest
public abstract class AbstractPostgresIsolationIT {

    /** Hazırlık betiğindeki servisler: infra/postgres/init/10-service-schemas.sh. */
    private static final List<String> SCHEMAS =
            List.of("inventory", "booking", "payment", "notification", "saga", "membership");

    /** Flyway'in geçmiş tabloları: servisin (varsayılan ad) ve platformun kendi migration'larınınki (ADR-0026). */
    private static final List<String> HISTORIES = List.of("flyway_schema_history", "platform_schema_history");

    /** Servisin geçmiş tablosu: hiç migration'ı olmayan serviste de açılır. */
    private static final String HISTORY = HISTORIES.getFirst();

    /** PostgreSQL'in "yetki yetersiz" hata kodu (SQLSTATE 42501). */
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    protected JdbcTemplate jdbc;

    @Value("${reservation.persistence.schema}")
    protected String schema;

    private String owner() {
        return schema + "_owner";
    }

    @Test
    void connectsAsTheApplicationRoleIntoItsOwnSchema() {
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(schema);
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo(schema);
    }

    @Test
    void migrationsRanAsTheSchemaOwner() {
        // Geçmiş tabloları migration'ı olmayan serviste de açılır; onları da sahip açmış olmalı.
        for (String history : HISTORIES) {
            assertThat(jdbc.queryForObject(
                            "select tableowner from pg_tables where schemaname = ? and tablename = ?",
                            String.class,
                            schema,
                            history))
                    .as(history)
                    .isEqualTo(owner());
            assertThat(jdbc.queryForList("select installed_by from " + history, String.class))
                    .allSatisfy(user -> assertThat(user).isEqualTo(owner()));
        }
        assertThat(jdbc.queryForList(
                        "select tablename from pg_tables where schemaname = ? and tableowner <> ?",
                        String.class,
                        schema,
                        owner()))
                .as("sahibi %s olmayan tablolar", owner())
                .isEmpty();
    }

    /** Hazırlık betiğindeki varsayılan yetkiler: sahibin açtığı her tabloda yalnızca veri yetkileri. */
    @Test
    void applicationReadsAndWritesEveryMigratedTable() {
        List<@Nullable String> tables = jdbc.queryForList(
                "select tablename from pg_tables where schemaname = ? and tablename <> all (?)",
                String.class,
                schema,
                HISTORIES.toArray(String[]::new));
        for (@Nullable String table : tables) {
            String qualified = schema + "." + table;
            assertThat(jdbc.queryForObject(
                            "select has_table_privilege(?, 'SELECT, INSERT, UPDATE, DELETE')",
                            Boolean.class,
                            qualified))
                    .as("%s üzerinde veri yetkileri", qualified)
                    .isTrue();
            assertThat(jdbc.queryForObject("select has_table_privilege(?, 'TRUNCATE')", Boolean.class, qualified))
                    .as("%s üzerinde TRUNCATE", qualified)
                    .isFalse();
        }
    }

    @Test
    void applicationCannotChangeTheSchema() {
        assertDenied("create table isolation_probe (id int)");
        assertThat(jdbc.queryForObject("select has_schema_privilege(?, 'CREATE')", Boolean.class, schema))
                .isFalse();
    }

    /** Platformun afterMigrate.sql callback'i: geçmiş silinirse Flyway migration'ları yeniden çalıştırmaya kalkar. */
    @Test
    void applicationCannotRewriteTheMigrationHistory() {
        for (String history : HISTORIES) {
            assertThat(jdbc.queryForObject("select count(*) from " + history, Integer.class))
                    .isNotNull();
            assertDenied("delete from " + history);
            assertDenied("update " + history + " set checksum = 0");
        }
    }

    @Test
    void cannotWriteToPublic() {
        assertDenied("create table public.isolation_probe (id int)");
    }

    @Test
    void cannotReachAnotherServicesSchema() {
        SCHEMAS.stream().filter(other -> !other.equals(schema)).forEach(other -> {
            assertDenied("create table " + other + ".isolation_probe (id int)");
            assertDenied("select * from " + other + "." + HISTORY);
        });
    }

    private void assertDenied(String sql) {
        assertThatThrownBy(() -> jdbc.execute(sql))
                .as(sql)
                .isInstanceOfSatisfying(
                        DataAccessException.class,
                        exception -> assertThat(exception.getMostSpecificCause())
                                .isInstanceOfSatisfying(
                                        SQLException.class,
                                        cause -> assertThat(cause.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE)));
    }
}
