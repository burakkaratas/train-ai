package com.ticketing.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.platform.test.TicketingPostgres;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * {@code V3__venue_and_seats.sql} var olan veriyi taşır (ADR-0031). Servisin şeması zaten en son sürümde; bu test kendi
 * boş PostgreSQL'ini açar, göçleri V2'ye kadar çalıştırır, step-04.2'deki biçimde etkinlikler ekler, sonra V3'ü
 * çalıştırır. Yalnızca servisin göçleri ({@code db/migration}); platformun tablosu ve rolleri burada gerekmez.
 */
class VenueMigrationIT {

    private static final Instant STARTS_AT = Instant.parse("2030-06-01T18:00:00Z");

    @SuppressWarnings("resource") // afterEach kapatır
    private final PostgreSQLContainer postgres = new PostgreSQLContainer(TicketingPostgres.IMAGE);

    private JdbcTemplate jdbc = new JdbcTemplate();

    @BeforeEach
    void migrateToTheOldSchema() {
        postgres.start();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        flyway("2").migrate();
    }

    @AfterEach
    void stop() {
        postgres.stop();
    }

    /**
     * Her etkinliğe kendi "venue" metniyle bir salon: GENEL bölümü, capacity kadar koltuk, 100'lük sıralar; fiyat 0 TRY.
     * Yayınlanmışın koltukları da oluşur, taslağın oluşmaz. Eski sütunlar kalkar.
     */
    @Test
    void oldEventsGetASingleSectionVenue() {
        UUID draft = insertOldEvent("Harbiye", 250, "DRAFT");
        UUID published = insertOldEvent("İzmir Arena", 30, "PUBLISHED");

        flyway("latest").migrate();

        assertThat(jdbc.queryForObject(
                        "select v.name from venue v join event e on e.venue_id = v.id where e.id = ?",
                        String.class,
                        draft))
                .isEqualTo("Harbiye");
        assertThat(jdbc.queryForList(
                        "select r.section || '/' || r.label || '/' || r.seats from venue_row r"
                                + " join event e on e.venue_id = r.venue_id where e.id = ? order by r.position",
                        String.class,
                        draft))
                .containsExactly("GENEL/1/100", "GENEL/2/100", "GENEL/3/50");
        assertThat(jdbc.queryForObject(
                        "select section || ' ' || amount || ' ' || currency from event_price where event_id = ?",
                        String.class,
                        published))
                .isEqualTo("GENEL 0.00 TRY");
        assertThat(count("select count(*) from event_seat where event_id = ?", published))
                .isEqualTo(30);
        assertThat(count("select count(*) from event_seat where event_id = ?", draft))
                .isZero();
        assertThat(count("select count(*) from information_schema.columns where table_name = 'event'"
                        + " and column_name in ('venue', 'capacity')"))
                .isZero();
    }

    /** Domain'in sınırını aşan eski etkinlik: göç durur, uygulama okuyamayacağı bir salonla açılmaz. */
    @Test
    void anEventLargerThanTheLimitStopsTheMigration() {
        insertOldEvent("Stadyum", 20_001, "DRAFT");

        assertThatThrownBy(() -> flyway("latest").migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("capacity > 20000");
        assertThat(count("select count(*) from information_schema.tables where table_name = 'venue'"))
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

    private UUID insertOldEvent(String venue, int capacity, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into event (id, organizer_id, name, venue, starts_at, capacity, status)"
                        + " values (?, ?, 'Konser', ?, ?, ?, ?)",
                id,
                UUID.randomUUID(),
                venue,
                Timestamp.from(STARTS_AT),
                capacity,
                status);
        return id;
    }

    private int count(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }
}
