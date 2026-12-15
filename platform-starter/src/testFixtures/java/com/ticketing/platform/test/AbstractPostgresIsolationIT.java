package com.ticketing.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Servisin veritabanı sınırı (ADR-0022): servis kendi rolüyle bağlanır, yalnızca kendi şemasına yazar, başka servisin
 * şemasına ve public'e erişemez. Veritabanı olan her serviste beş satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class PostgresIsolationIT extends AbstractPostgresIsolationIT {}
 * }</pre>
 *
 * <p>Bağlantı uygulamanın kendi ayarlarıyla açılır (platform-starter varsayılanları); testteki tek fark adres:
 * {@link TicketingPostgres}.
 */
@SpringBootTest
public abstract class AbstractPostgresIsolationIT {

    /** Hazırlık betiğindeki servisler: postgres/init/10-service-schemas.sh. */
    private static final List<String> SCHEMAS = List.of("event", "booking", "payment", "notification");

    /** PostgreSQL'in "yetki yetersiz" hata kodu (SQLSTATE 42501). */
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    protected JdbcTemplate jdbc;

    @Value("${ticketing.persistence.schema}")
    protected String schema;

    @Test
    void connectsAsTheServiceRoleIntoItsOwnSchema() {
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(schema);
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo(schema);
    }

    @Test
    void createsTablesInItsOwnSchema() {
        jdbc.execute("create table isolation_probe (id int)");
        try {
            assertThat(jdbc.queryForObject(
                            "select table_schema from information_schema.tables where table_name = 'isolation_probe'",
                            String.class))
                    .isEqualTo(schema);
        } finally {
            jdbc.execute("drop table isolation_probe");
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
            assertDenied("select * from " + other + ".isolation_probe");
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
