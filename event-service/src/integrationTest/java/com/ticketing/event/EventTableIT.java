package com.ticketing.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code V1__create_event.sql} (ADR-0023): tablo uygulamanın rolüyle yazılabilir ve kısıtları domain kurallarını tekrar
 * eder. Düz SQL ile, adapter'ı atlayarak: domain kurallarını geçmeyen bir yazımı (elle SQL, başka bir araç) da tablo
 * reddeder. Adapter'ın kendisi: {@code adapter.out.persistence.JpaEventRepositoryIT}.
 */
@SpringBootTest
class EventTableIT {

    /** PostgreSQL "check kısıtı ihlali" (SQLSTATE 23514). */
    private static final String CHECK_VIOLATION = "23514";

    private static final Instant STARTS_AT = Instant.parse("2030-06-01T18:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void deleteRows() {
        jdbc.update("delete from event");
    }

    @Test
    void storesAnEvent() {
        UUID id = insert("Konser", "Harbiye", 100, "DRAFT");

        assertThat(jdbc.queryForObject("select name from event where id = ?", String.class, id))
                .isEqualTo("Konser");
        // timestamptz: an olduğu gibi, UTC olarak geri gelir; sunucunun saat diliminden etkilenmez.
        assertThat(jdbc.queryForObject("select starts_at from event where id = ?", OffsetDateTime.class, id))
                .isEqualTo(STARTS_AT.atOffset(ZoneOffset.UTC));
    }

    @Test
    void capacityMustBePositive() {
        assertCheckViolation(() -> insert("Konser", "Harbiye", 0, "DRAFT"));
    }

    @Test
    void nameAndVenueMustNotBeBlank() {
        assertCheckViolation(() -> insert("  ", "Harbiye", 100, "DRAFT"));
        assertCheckViolation(() -> insert("Konser", "", 100, "DRAFT"));
    }

    @Test
    void statusMustBeKnown() {
        assertCheckViolation(() -> insert("Konser", "Harbiye", 100, "ARCHIVED"));
    }

    private UUID insert(String name, String venue, int capacity, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into event (id, organizer_id, name, venue, starts_at, capacity, status)"
                        + " values (?, ?, ?, ?, ?, ?, ?)",
                id,
                UUID.randomUUID(),
                name,
                venue,
                Timestamp.from(STARTS_AT),
                capacity,
                status);
        return id;
    }

    private static void assertCheckViolation(Runnable insert) {
        assertThatThrownBy(insert::run)
                .isInstanceOfSatisfying(
                        DataAccessException.class,
                        exception -> assertThat(exception.getMostSpecificCause())
                                .isInstanceOfSatisfying(
                                        SQLException.class,
                                        cause -> assertThat(cause.getSQLState()).isEqualTo(CHECK_VIOLATION)));
    }
}
