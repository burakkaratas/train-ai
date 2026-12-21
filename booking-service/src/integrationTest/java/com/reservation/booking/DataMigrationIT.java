package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.test.ReservationPostgres;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * {@code V6__booking_provider_required_contact.sql} (ADR-0057 daraltması, ADR-0072) var olan veriyle. Servisin şeması
 * zaten en son sürümde; bu test kendi boş PostgreSQL'ini açar, göçleri V5'e kadar çalıştırır (sağlayıcı boş olabilir),
 * step-08.1'deki biçimde rezervasyonlar ekler, sonra V6'yı çalıştırır. Yalnızca servisin göçleri ({@code db/migration});
 * platformun tabloları (Quartz) burada yok, V6'nın onları silen adımı boşa geçer.
 */
class DataMigrationIT {

    private static final Instant CREATED_AT = Instant.parse("2026-12-01T10:00:00Z");

    @SuppressWarnings("resource") // afterEach kapatır
    private final PostgreSQLContainer postgres = new PostgreSQLContainer(ReservationPostgres.IMAGE);

    private JdbcTemplate jdbc = new JdbcTemplate();

    /** UUID v7 biçiminde, ilk partition'ın sınırının (göçün çalıştığı ayın sonu) altında. */
    private int sequence;

    @BeforeEach
    void migrateToTheOldSchema() {
        postgres.start();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        flyway("5").migrate();
    }

    @AfterEach
    void stop() {
        postgres.stop();
    }

    /** Doldurulmuş rezervasyonlar: sağlayıcı yerinde kalır, sütun zorunlu olur; alıcının sütunları boş gelir. */
    @Test
    void filledBookingsKeepTheirProviderAndHaveNoRecipient() {
        UUID provider = UUID.randomUUID();
        UUID booking = insertOldBooking(provider);

        flyway("latest").migrate();

        assertThat(jdbc.queryForObject("select provider_id from booking where id = ?", UUID.class, booking))
                .isEqualTo(provider);
        assertThat(jdbc.queryForObject(
                        "select is_nullable from information_schema.columns where table_name = 'booking'"
                                + " and column_name = 'provider_id'",
                        String.class))
                .isEqualTo("NO");
        assertThat(jdbc.queryForObject(
                        "select contact_email is null and contact_locale is null from booking where id = ?",
                        Boolean.class,
                        booking))
                .isTrue();
        assertThatThrownBy(() -> jdbc.update("update booking set provider_id = null where id = ?", booking))
                .hasMessageContaining("provider_id");
    }

    /**
     * Doldurma bitmemiş: göç kaç rezervasyonun sağlayıcısız kaldığını söyleyerek durur, servis açılmaz. Göç bir
     * işlemde: alıcının sütunları da eklenmez.
     */
    @Test
    void aBookingWithoutAProviderStopsTheMigration() {
        insertOldBooking(UUID.randomUUID());
        insertOldBooking(null);
        insertOldBooking(null);

        assertThatThrownBy(() -> flyway("latest").migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("2 rezervasyonun sağlayıcısı yok");
        assertThat(jdbc.queryForObject(
                        "select count(*) from information_schema.columns where table_name = 'booking'"
                                + " and column_name like 'contact_%'",
                        Integer.class))
                .as("göç bir işlemde: yarım kalmaz")
                .isZero();
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private UUID insertOldBooking(@Nullable UUID provider) {
        UUID id = new UUID(0x019b1c3e_0000_7000L, 0x8000_0000_0000_0000L | ++sequence);
        jdbc.update(
                "insert into booking (id, customer_id, provider_id, kind, hold_id, event_id, price_amount,"
                        + " price_currency, status, expires_at, created_at)"
                        + " values (?, ?, ?, 'SLOT', ?, ?, 250.00, 'TRY', 'PENDING_PAYMENT', ?, ?)",
                id,
                UUID.randomUUID(),
                provider,
                UUID.randomUUID(),
                UUID.randomUUID(),
                Timestamp.from(CREATED_AT.plusSeconds(600)),
                Timestamp.from(CREATED_AT));
        return id;
    }
}
