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
 * {@code V5__membership_contact_cleared.sql} ve {@code V7__membership_contact_dropped.sql} (ADR-0108) var olan veriyle: servisin şeması zaten en son sürümde, bu test
 * kendi boş PostgreSQL'ini açar, V4'e kadar göçürür, alıcısı saklanmış bir üyelik ekler, sonra göçleri çalıştırır.
 */
class DataMigrationIT {

    @Test
    void storedContactsAreClearedThenDroppedAndTheMembershipStays() {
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

            migrate(postgres, "6");

            assertThat(jdbc.queryForMap("select status, contact_email, contact_locale from membership"))
                    .containsAllEntriesOf(Map.of("status", "PENDING_PAYMENT"))
                    .containsEntry("contact_email", null)
                    .containsEntry("contact_locale", null);

            // Geçişte eski podun V5'ten sonra yazdığı adres sütunla birlikte gider, diskteki satırda da kalmaz (#97).
            jdbc.update("update membership set contact_email = 'ayse@reservation.test', contact_locale = 'tr'");
            assertThat(storedOnDisk(jdbc, "membership", "ayse@reservation.test"))
                    .isTrue();

            migrate(postgres, "latest");

            assertThat(jdbc.queryForMap("select * from membership"))
                    .containsEntry("status", "PENDING_PAYMENT")
                    .doesNotContainKeys("contact_email", "contact_locale");
            assertThat(storedOnDisk(jdbc, "membership", "ayse@reservation.test"))
                    .isFalse();
        }
    }

    /** Diskteki satırlarda aranır: kaldırılan sütunun değeri sorguda görünmez ama satırın içinde kalabilir. */
    private static boolean storedOnDisk(JdbcTemplate jdbc, String table, String text) {
        jdbc.execute("create extension if not exists pageinspect");
        // Güncellemenin bıraktığı ölü satırları temizler; yalnızca yaşayan satırlar kalır.
        jdbc.execute("vacuum " + table);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                  select from generate_series(0, pg_relation_size(?::regclass) / 8192 - 1) page,
                              heap_page_items(get_raw_page(?, page::int)) item
                   where position(convert_to(?, 'UTF8') in item.t_data) > 0)""", Boolean.class, table, table, text));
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
