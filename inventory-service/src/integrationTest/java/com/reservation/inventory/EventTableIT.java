package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Tablolar (ADR-0023, ADR-0031): uygulamanın rolüyle yazılabilir ve kısıtları domain kurallarını tekrar eder. Düz SQL
 * ile, adapter'ı atlayarak: domain kurallarını geçmeyen bir yazımı (elle SQL, başka bir araç) da tablo reddeder.
 * Adapter'ın kendisi: {@code adapter.out.persistence.JpaEventRepositoryIT}.
 */
@SpringBootTest
class EventTableIT {

    /** PostgreSQL "check kısıtı ihlali" (SQLSTATE 23514). */
    private static final String CHECK_VIOLATION = "23514";

    /** PostgreSQL "yabancı anahtar ihlali" (SQLSTATE 23503). */
    private static final String FOREIGN_KEY_VIOLATION = "23503";

    private static final Instant STARTS_AT = Instant.parse("2030-06-01T18:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID resource = UUID.randomUUID();

    @BeforeEach
    void insertAResource() {
        jdbc.update("insert into resource (id, owner_id, name) values (?, ?, 'Harbiye')", resource, UUID.randomUUID());
    }

    /** Yalnızca bu testin kaynağı ve etkinlikleri: başka testlerin kalıcı satırlarına dokunulmaz. */
    @AfterEach
    void deleteRows() {
        String events = "(select id from event where resource_id = ?)";
        jdbc.update("delete from resource_occupancy where resource_id = ?", resource);
        jdbc.update("delete from event_seat where event_id in " + events, resource);
        jdbc.update("delete from event_price where event_id in " + events, resource);
        jdbc.update("delete from event where resource_id = ?", resource);
        jdbc.update("delete from resource_row where resource_id = ?", resource);
        jdbc.update("delete from resource where id = ?", resource);
    }

    @Test
    void storesAnEvent() {
        UUID id = insert("Konser", resource, "DRAFT");

        assertThat(jdbc.queryForObject("select name from event where id = ?", String.class, id))
                .isEqualTo("Konser");
        // timestamptz: an olduğu gibi, UTC olarak geri gelir; sunucunun saat diliminden etkilenmez.
        assertThat(jdbc.queryForObject("select starts_at from event where id = ?", OffsetDateTime.class, id))
                .isEqualTo(STARTS_AT.atOffset(ZoneOffset.UTC));
    }

    @Test
    void nameMustNotBeBlank() {
        assertViolation(CHECK_VIOLATION, () -> insert("  ", resource, "DRAFT"));
    }

    @Test
    void statusMustBeKnown() {
        assertViolation(CHECK_VIOLATION, () -> insert("Konser", resource, "ARCHIVED"));
    }

    /** ADR-0036: bitiş başlangıçtan sonra. */
    @Test
    void theEndMustBeAfterTheStart() {
        UUID id = insert("Konser", resource, "DRAFT");
        assertViolation(CHECK_VIOLATION, () -> jdbc.update("update event set ends_at = starts_at where id = ?", id));
    }

    /**
     * ADR-0036: aynı kaynakta kesişen iki aralık olmaz (dışlama kısıtı, {@code 23P01}); başka kaynakta ve arka arkaya
     * ({@code [)}) olur. Uygulamayı atlayan yazmada da.
     */
    @Test
    void occupiedRangesOfAResourceDoNotOverlap() {
        hold("2030-06-01T10:00:00Z", "2030-06-01T12:00:00Z", "2030-06-01T12:00:00Z");
        hold("2030-06-01T12:00:00Z", "2030-06-01T14:00:00Z", "2030-06-01T14:00:00Z");

        assertViolation("23P01", () -> hold("2030-06-01T11:00:00Z", "2030-06-01T13:00:00Z", "2030-06-01T13:00:00Z"));
        assertViolation(
                CHECK_VIOLATION,
                () -> jdbc.update(
                        "update resource_occupancy set period = tstzrange(lower(period), upper(period), '(]')"
                                + " where resource_id = ?",
                        resource));
    }

    /**
     * ADR-0037: satır ya etkinliğin ya tutmanın; tutmanın alanları birlikte. Kaplanan aralık kiralananla başlar ve onu
     * içerir (ardından hazırlık süresi).
     */
    @Test
    void anOccupancyRowIsAnEventOrACompleteHold() {
        assertViolation(
                CHECK_VIOLATION,
                () -> jdbc.update(
                        "insert into resource_occupancy (resource_id, period)"
                                + " values (?, tstzrange('2030-06-02T10:00:00Z', '2030-06-02T12:00:00Z'))",
                        resource));
        assertViolation(
                CHECK_VIOLATION,
                () -> jdbc.update(
                        "insert into resource_occupancy (resource_id, period, hold_id, holder_id, booked)"
                                + " values (?, tstzrange('2030-06-02T10:00:00Z', '2030-06-02T12:00:00Z'), ?, ?,"
                                + " tstzrange('2030-06-02T10:00:00Z', '2030-06-02T12:00:00Z'))",
                        resource,
                        UUID.randomUUID(),
                        UUID.randomUUID()));
        assertViolation(
                CHECK_VIOLATION,
                () -> hold(
                        "2030-06-02T10:00:00Z",
                        "2030-06-02T12:00:00Z",
                        "2030-06-02T10:00:00Z",
                        "2030-06-02T13:00:00Z"));
        assertViolation(
                CHECK_VIOLATION,
                () -> hold(
                        "2030-06-02T10:30:00Z",
                        "2030-06-02T12:00:00Z",
                        "2030-06-02T10:00:00Z",
                        "2030-06-02T11:00:00Z"));

        hold("2030-06-02T10:00:00Z", "2030-06-02T12:30:00Z", "2030-06-02T12:00:00Z");
    }

    /** ADR-0037: kiralama koşulları beşi birlikte ve {@code RentalTerms} kurallarıyla. */
    @Test
    void rentalTermsAreChecked() {
        String sql = "update resource set rental_hourly_amount = ?, rental_currency = ?, rental_increment_minutes = ?,"
                + " rental_min_minutes = ?, rental_max_minutes = ? where id = ?";

        jdbc.update(sql, new BigDecimal("400.00"), "TRY", 30, 60, 480, resource);
        jdbc.update(sql, null, null, null, null, null, resource);

        assertViolation(
                CHECK_VIOLATION, () -> jdbc.update(sql, new BigDecimal("400.00"), "TRY", 30, 60, null, resource));
        assertViolation(CHECK_VIOLATION, () -> jdbc.update(sql, new BigDecimal("400.00"), "TRY", 7, 70, 140, resource));
        assertViolation(
                CHECK_VIOLATION, () -> jdbc.update(sql, new BigDecimal("400.00"), "TRY", 30, 45, 480, resource));
        assertViolation(
                CHECK_VIOLATION, () -> jdbc.update(sql, new BigDecimal("400.00"), "TRY", 30, 480, 60, resource));
        assertViolation(
                CHECK_VIOLATION,
                () -> jdbc.update(sql, new BigDecimal("400.00"), "TRY", 30, 60, 31 * 1440 + 30, resource));
        assertViolation(CHECK_VIOLATION, () -> jdbc.update(sql, new BigDecimal("-1"), "TRY", 30, 60, 480, resource));
    }

    @Test
    void theResourceMustExist() {
        assertViolation(FOREIGN_KEY_VIOLATION, () -> insert("Konser", UUID.randomUUID(), "DRAFT"));
    }

    /** Sıra: bölüm kodu ve sıra adı biçimi, koltuk sayısı 1-200. */
    @Test
    void resourceRowsAreChecked() {
        row(0, "A", "1", 200);
        assertViolation(CHECK_VIOLATION, () -> row(1, "A", "2", 0));
        assertViolation(CHECK_VIOLATION, () -> row(1, "A", "2", 201));
        assertViolation(CHECK_VIOLATION, () -> row(1, "a", "2", 10));
        assertViolation(CHECK_VIOLATION, () -> row(1, "A", "2 B", 10));
    }

    @Test
    void pricesAreChecked() {
        UUID event = insert("Konser", resource, "DRAFT");
        String sql = "insert into event_price (event_id, section, amount, currency) values (?, ?, ?, ?)";

        jdbc.update(sql, event, "A", BigDecimal.ZERO, "TRY");
        assertViolation(CHECK_VIOLATION, () -> jdbc.update(sql, event, "B", new BigDecimal("-1"), "TRY"));
        assertViolation(CHECK_VIOLATION, () -> jdbc.update(sql, event, "B", BigDecimal.ONE, "try"));
    }

    /** Koltuğun kimliği veritabanında üretilir (UUID v7), durumu AVAILABLE başlar; bilinmeyen durum reddedilir. */
    @Test
    void seatsGetAnIdAndStartAvailable() {
        UUID event = insert("Konser", resource, "PUBLISHED");
        String sql = "insert into event_seat (event_id, section, row_position, row_label, number)"
                + " values (?, 'A', 0, '1', ?)";
        jdbc.update(sql, event, 1);

        assertThat(jdbc.queryForObject("select status from event_seat where event_id = ?", String.class, event))
                .isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject(
                        "select uuid_extract_version(id) from event_seat where event_id = ?", Integer.class, event))
                .isEqualTo(7);
        assertViolation(CHECK_VIOLATION, () -> jdbc.update(sql, event, 0));
        assertViolation(
                CHECK_VIOLATION, () -> jdbc.update("update event_seat set status = 'HELD' where event_id = ?", event));
        // Tutma (ADR-0032): üç sütun birlikte dolu ya da birlikte boş; HELD yazılmaz, süreden hesaplanır.
        assertViolation(
                CHECK_VIOLATION,
                () -> jdbc.update("update event_seat set hold_id = ? where event_id = ?", UUID.randomUUID(), event));
        jdbc.update(
                "update event_seat set hold_id = ?, hold_owner = ?, held_until = now() where event_id = ?",
                UUID.randomUUID(),
                UUID.randomUUID(),
                event);
    }

    private UUID insert(String name, UUID resourceId, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into event (id, provider_id, name, resource_id, starts_at, ends_at, status)"
                        + " values (?, ?, ?, ?, ?, ?, ?)",
                id,
                UUID.randomUUID(),
                name,
                resourceId,
                Timestamp.from(STARTS_AT),
                Timestamp.from(STARTS_AT.plusSeconds(7200)),
                status);
        return id;
    }

    private void row(int position, String section, String label, int seats) {
        jdbc.update(
                "insert into resource_row (resource_id, position, section, label, seats) values (?, ?, ?, ?, ?)",
                resource,
                position,
                section,
                label,
                seats);
    }

    /** Kiralanan aralık {@code from}'da başlar. */
    private void hold(String from, String to, String bookedTo) {
        hold(from, to, from, bookedTo);
    }

    /** Bu testin kaynağında bir tutma satırı: kaplanan aralık {@code from}-{@code to}, kiralanan {@code bookedFrom}-{@code bookedTo}. */
    private void hold(String from, String to, String bookedFrom, String bookedTo) {
        jdbc.update(
                "insert into resource_occupancy (resource_id, period, hold_id, holder_id, booked, price_amount,"
                        + " price_currency, expires_at) values (?, tstzrange(?::timestamptz, ?::timestamptz), ?, ?,"
                        + " tstzrange(?::timestamptz, ?::timestamptz), 100, 'TRY', now() + interval '10 minutes')",
                resource,
                from,
                to,
                UUID.randomUUID(),
                UUID.randomUUID(),
                bookedFrom,
                bookedTo);
    }

    private static void assertViolation(String sqlState, Runnable insert) {
        assertThatThrownBy(insert::run)
                .isInstanceOfSatisfying(
                        DataAccessException.class,
                        exception -> assertThat(exception.getMostSpecificCause())
                                .isInstanceOfSatisfying(
                                        SQLException.class,
                                        cause -> assertThat(cause.getSQLState()).isEqualTo(sqlState)));
    }
}
