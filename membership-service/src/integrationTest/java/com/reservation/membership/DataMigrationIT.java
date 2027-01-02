package com.reservation.membership;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationPostgres;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * {@code V5__membership_contact_cleared.sql} (ADR-0108) var olan veriyle: servisin şeması zaten en son sürümde, bu test
 * kendi boş PostgreSQL'ini açar, V4'e kadar göçürür, alıcısı saklanmış bir üyelik ekler, sonra göçü çalıştırır.
 */
class DataMigrationIT {

    @Test
    void storedContactsAreClearedAndTheMembershipStays() {
        try (var postgres = new PostgreSQLContainer(ReservationPostgres.IMAGE)) {
            postgres.start();
            var jdbc = new JdbcTemplate(
                    new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
            // V1 uygulamanın rolünden yetki alır; rolü hazırlık betiği açar (infra/postgres/init).
            jdbc.execute("create role membership");
            migrate(postgres, "4");
            jdbc.execute("""
                    with p as (insert into plan (id, provider_id, name, created_at)
                               values (gen_random_uuid(), gen_random_uuid(), 'Altın', now()) returning id, provider_id),
                         v as (insert into plan_version (plan_id, number, price_amount, price_currency, period_months,
                                                         discount_percent, early_access_hours, published_at)
                               select id, 1, 100, 'TRY', 1, 10, 0, now() from p)
                    insert into membership (id, customer_id, provider_id, plan_id, plan_version, status, period,
                                            payment_attempt, payment_method, pay_by, created_at, updated_at, revision,
                                            contact_email, contact_locale)
                    select gen_random_uuid(), gen_random_uuid(), provider_id, id, 1, 'PENDING_PAYMENT', 1, 1, 'card', now(),
                           now(), now(), 1, 'ayse@reservation.test', 'tr' from p""");

            migrate(postgres, "latest");

            assertThat(jdbc.queryForMap("select status, contact_email, contact_locale from membership"))
                    .containsAllEntriesOf(Map.of("status", "PENDING_PAYMENT"))
                    .containsEntry("contact_email", null)
                    .containsEntry("contact_locale", null);
        }
    }

    private static void migrate(PostgreSQLContainer postgres, String target) {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                // Platformun ayarı: V4 indeksi CONCURRENTLY kurar, Flyway'in işlem kilidi onu sonsuza kadar bekletirdi.
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .placeholders(Map.of("application_role", "membership"))
                .target(target)
                .load()
                .migrate();
    }
}
