package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.test.ReservationPostgres;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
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
 * {@code V3__venue_and_seats.sql} (ADR-0031), {@code V5__rename_organizer_to_provider.sql} (ADR-0035),
 * {@code V6__resource_and_occupancy.sql} (ADR-0036), {@code V8__seat_to_slot.sql} (ADR-0038) ve
 * {@code V9__standing_section_and_pool.sql} (ADR-0040) var olan veriyi taşır. Servisin şeması zaten en son sürümde; bu test
 * kendi boş PostgreSQL'ini açar, göçleri V2'ye kadar çalıştırır, step-04.2'deki biçimde etkinlikler ekler, sonra
 * sınanan göçe kadar çalıştırır. Yalnızca servisin göçleri ({@code db/migration}) ve yöneticinin kurduğu eklenti; platformun
 * tablosu ve rolleri burada gerekmez.
 */
class DataMigrationIT {

    private static final Instant STARTS_AT = Instant.parse("2030-06-01T18:00:00Z");

    @SuppressWarnings("resource") // afterEach kapatır
    private final PostgreSQLContainer postgres = new PostgreSQLContainer(ReservationPostgres.IMAGE);

    private JdbcTemplate jdbc = new JdbcTemplate();

    @BeforeEach
    void migrateToTheOldSchema() {
        postgres.start();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        // Yöneticinin işi (infra/postgres/init): V6 eklentiyi kurmaz, var olduğunu denetler.
        jdbc.execute("create schema extensions");
        jdbc.execute("create extension btree_gist schema extensions");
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

        flyway("3").migrate();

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

        assertThatThrownBy(() -> flyway("3").migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("capacity > 20000");
        assertThat(count("select count(*) from information_schema.tables where table_name = 'venue'"))
                .as("göç bir işlemde: yarım kalmaz")
                .isZero();
    }

    /** {@code V5}: sütun ve indeks yeniden adlandırılır, sahibin kimliği yerinde kalır (ADR-0035). */
    @Test
    void theOrganizerBecomesTheProviderWithItsData() {
        UUID organizer = UUID.randomUUID();
        UUID event = insertOldEvent("Harbiye", 10, "DRAFT", organizer);

        flyway("5").migrate();

        assertThat(jdbc.queryForObject("select provider_id from event where id = ?", UUID.class, event))
                .isEqualTo(organizer);
        assertThat(count("select count(*) from information_schema.columns where table_name = 'event'"
                        + " and column_name = 'organizer_id'"))
                .isZero();
        assertThat(count("select count(*) from pg_indexes where indexname = 'event_provider_id_idx'"))
                .isOne();
    }

    /**
     * {@code V6}: salon kaynak olur, etkinliğe 2 saatlik bir bitiş gelir, yayınlanmış etkinlik kaynağını kaplar; taslak
     * kaplamaz. Eski adlar kısıtlardan da kalkar.
     */
    @Test
    void publishedEventsOccupyTheirResource() {
        UUID draft = insertOldEvent("Harbiye", 10, "DRAFT");
        UUID published = insertOldEvent("İzmir Arena", 10, "PUBLISHED");

        flyway("latest").migrate();

        assertThat(jdbc.queryForObject(
                        "select ends_at - starts_at = interval '2 hours' from event where id = ?",
                        Boolean.class,
                        published))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "select lower(o.period) = e.starts_at and upper(o.period) = e.ends_at"
                                + " from resource_occupancy o join event e on e.id = o.event_id where e.id = ?",
                        Boolean.class,
                        published))
                .as("hazırlık süresi 0: aralık etkinliğin kendisi")
                .isTrue();
        assertThat(count("select count(*) from resource_occupancy where event_id = ?", draft))
                .isZero();
        assertThat(count("select count(*) from information_schema.tables where table_name like 'venue%'"))
                .isZero();
        assertThat(count("select count(*) from pg_constraint where conname ~ 'venue|organizer'"))
                .isZero();
    }

    /**
     * {@code V8}: koltuk slot olur (ADR-0038). Yayınlanmış etkinliğin satırları ve sıranın sayısı yerinde kalır; eski ad
     * ne tabloda ne sütunda ne kısıtta ne indekste kalır.
     */
    @Test
    void seatsBecomeSlotsWithTheirData() {
        UUID published = insertOldEvent("İzmir Arena", 30, "PUBLISHED");

        flyway("latest").migrate();

        assertThat(count("select count(*) from event_slot where event_id = ?", published))
                .isEqualTo(30);
        assertThat(count(
                        "select coalesce(sum(r.slots), 0) from resource_row r join event e"
                                + " on e.resource_id = r.resource_id where e.id = ?",
                        published))
                .isEqualTo(30);
        assertThat(count("select count(*) from information_schema.tables where table_name like '%seat%'"))
                .isZero();
        assertThat(count("select count(*) from information_schema.columns where column_name like '%seat%'"))
                .isZero();
        assertThat(count("select count(*) from pg_constraint where conname ~ 'seat'"))
                .isZero();
        assertThat(count("select count(*) from pg_indexes where indexname ~ 'seat'"))
                .isZero();
    }

    /**
     * {@code V9}: ayakta bölüm (ADR-0040). Var olan satırlar numaralı sıralar olarak kalır, havuz oluşmaz; bir satır
     * hem sıra hem kapasite olamaz.
     */
    @Test
    void existingRowsStayNumberedAndARowIsNeverBoth() {
        UUID published = insertOldEvent("Kadıköy Sahnesi", 30, "PUBLISHED");

        flyway("latest").migrate();

        assertThat(count(
                        "select count(*) from resource_row r join event e on e.resource_id = r.resource_id"
                                + " where e.id = ? and r.capacity is null and r.slots is not null",
                        published))
                .isOne();
        assertThat(count("select count(*) from event_pool")).isZero();
        assertThatThrownBy(() -> jdbc.update(
                        "insert into resource_row (resource_id, position, section, label, slots, capacity)"
                                + " select resource_id, 1, 'SAHA', 'A', 10, 100 from event where id = ?",
                        published))
                .hasMessageContaining("resource_row_numbered_or_standing");
        jdbc.update(
                "insert into resource_row (resource_id, position, section, capacity)"
                        + " select resource_id, 1, 'SAHA', 100 from event where id = ?",
                published);
    }

    /**
     * Aynı kaynakta aynı saatte iki yayınlanmış etkinlik: dışlama kısıtı taşımayı durdurur, göç bütünüyle geri alınır.
     * Hangisinin taşınacağına bir insan karar verir.
     */
    @Test
    void overlappingPublishedEventsStopTheMigration() {
        UUID first = insertOldEvent("Harbiye", 10, "PUBLISHED");
        UUID second = insertOldEvent("Harbiye", 10, "PUBLISHED");
        flyway("5").migrate();
        jdbc.update(
                "update event set venue_id = (select venue_id from event where id = ?) where id = ?", first, second);

        assertThatThrownBy(() -> flyway("latest").migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("resource_occupancy_no_overlap");
        assertThat(count("select count(*) from information_schema.tables where table_name = 'venue'"))
                .as("göç bir işlemde: yarım kalmaz")
                .isOne();
    }

    /** Eklenti yoksa göç ne yapılacağını söyleyerek durur; şemanın sahibi onu kendisi kuramaz. */
    @Test
    void withoutTheExtensionTheMigrationExplainsWhatIsMissing() {
        jdbc.execute("drop extension btree_gist");

        assertThatThrownBy(() -> flyway("latest").migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("btree_gist eklentisi extensions şemasında yok");
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                // Platformun varsayılanı (ADR-0052): Flyway'in transaction'lı kilidi açık bir transaction bırakır,
                // CREATE INDEX CONCURRENTLY (V11) onun bitmesini sonsuza dek bekler.
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .load();
    }

    private UUID insertOldEvent(String venue, int capacity, String status) {
        return insertOldEvent(venue, capacity, status, UUID.randomUUID());
    }

    private UUID insertOldEvent(String venue, int capacity, String status, UUID organizer) {
        UUID id = UUID.randomUUID();
        // V2'deki şema: sütunun adı V5'e kadar organizer_id (ADR-0035).
        jdbc.update(
                "insert into event (id, organizer_id, name, venue, starts_at, capacity, status)"
                        + " values (?, ?, 'Konser', ?, ?, ?, ?)",
                id,
                organizer,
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
