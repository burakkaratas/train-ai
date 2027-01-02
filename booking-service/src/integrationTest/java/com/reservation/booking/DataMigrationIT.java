package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.test.ReservationPostgres;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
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
 * Daraltma göçleri var olan veriyle: {@code V6__booking_provider_required_contact.sql} (ADR-0057 daraltması, ADR-0072),
 * {@code V10__booking_expiry_triggers_removed.sql} (ADR-0092 daraltması, #77), {@code V14} ve {@code V15} (ADR-0108). Servisin şeması zaten en son sürümde;
 * bu test kendi boş PostgreSQL'ini açar, göçleri eski sürüme kadar çalıştırır, eski biçimde veri ekler, sonra göçü
 * çalıştırır. Yalnızca servisin SQL göçleri ({@code db/migration}); platformun tabloları (Quartz) burada yok, V6 ve V10'un
 * onları silen adımı boşa geçer. V10'un testi Quartz'ın üç tablosunu platformun V3'ündeki tanımla kendisi açar.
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

    /** Doldurulmuş rezervasyonlar: sağlayıcı yerinde kalır, sütun zorunlu olur. */
    @Test
    void filledBookingsKeepTheirProvider() {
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
        assertThat(contactColumns()).as("göç bir işlemde: yarım kalmaz").isZero();
    }

    /** V14 (ADR-0108): saklanmış e-posta ve dil silinir, rezervasyon yerinde kalır. */
    @Test
    void storedContactsAreCleared() {
        flyway("13").migrate();
        UUID provider = UUID.randomUUID();
        UUID booking = insertOldBooking(provider);
        jdbc.update("update booking set contact_email = 'ayse@reservation.test', contact_locale = 'tr'");

        flyway("14").migrate();

        assertThat(jdbc.queryForObject("select b::text from booking b where id = ?", String.class, booking))
                .contains(provider.toString())
                .doesNotContain("@");
        assertThat(jdbc.queryForObject(
                        "select contact_email is null and contact_locale is null from booking where id = ?",
                        Boolean.class,
                        booking))
                .isTrue();
    }

    /**
     * V15 (ADR-0108 daraltması, #97): geçişte eski podun V14'ten sonra yazdığı adres sütunla birlikte gider, diskteki
     * satırda da kalmaz; rezervasyon yerinde kalır.
     */
    @Test
    void contactColumnsAreDroppedWithTheValuesWrittenByOldPods() {
        flyway("14").migrate();
        UUID provider = UUID.randomUUID();
        UUID booking = insertOldBooking(provider);
        jdbc.update("update booking set contact_email = 'ayse@reservation.test', contact_locale = 'tr'");
        String partition = Objects.requireNonNull(jdbc.queryForObject(
                "select tableoid::regclass::text from booking where id = ?", String.class, booking));
        assertThat(storedOnDisk(partition, "ayse@reservation.test")).isTrue();

        flyway("latest").migrate();

        assertThat(contactColumns()).as("üst tabloda ve partition'larda").isZero();
        assertThat(storedOnDisk(partition, "ayse@reservation.test")).isFalse();
        assertThat(jdbc.queryForObject("select provider_id from booking where id = ?", UUID.class, booking))
                .isEqualTo(provider);
    }

    /**
     * V11 (ADR-0094): eski rezervasyonlar nedensiz kalır; neden yalnızca iptalde ve iptalde zorunlu
     * ({@code booking_cancellation_check}), durum denetimi yeni iki durumu tanır.
     */
    @Test
    void aCancellationNeedsItsReasonAndOnlyACancellationHasOne() {
        UUID booking = insertOldBooking(UUID.randomUUID());

        flyway("latest").migrate();

        assertThat(jdbc.queryForObject("select cancellation_reason from booking where id = ?", String.class, booking))
                .isNull();
        assertThatThrownBy(() -> jdbc.update("update booking set status = 'CANCELLING' where id = ?", booking))
                .hasMessageContaining("booking_cancellation_check");
        assertThatThrownBy(
                        () -> jdbc.update("update booking set cancellation_reason = 'CUSTOMER' where id = ?", booking))
                .hasMessageContaining("booking_cancellation_check");
        // İptal eden rezervasyonun ödemesi var: ödeme kısıtı (V7) iptal durumlarında da ödemeyi ister.
        assertThat(jdbc.update(
                        "update booking set status = 'CANCELLING', cancellation_reason = 'CUSTOMER',"
                                + " payment_id = gen_random_uuid() where id = ?",
                        booking))
                .isEqualTo(1);
        assertThat(jdbc.update("update booking set status = 'CANCELLED' where id = ?", booking))
                .isEqualTo(1);
    }

    /**
     * V10: önceki sürümün rezervasyon başına tetikleri ve işi (booking-expiry) silinir; taramanın tekrarlayan tetiği ve
     * işi (recurring/booking-expiry-scan) kalır. Tablolar platformun V3'ünün tanımıyla (yalnızca üçü, FK'lar dahil).
     */
    @Test
    void leftoverExpiryTriggersAndTheirJobAreRemovedAndTheScanStays() {
        // V9 bir Java göçü (ExpiryDueIndexMigration), yalnızca SQL konumuyla görünmez: V8'e kadar.
        flyway("8").migrate();
        createQuartzTables();
        insertJob("booking-expiry", "booking", "com.reservation.booking.adapter.in.scheduling.BookingExpiryJob");
        insertJob(
                "booking-expiry-scan",
                "recurring",
                "com.reservation.booking.adapter.in.scheduling.BookingExpiryScanJob");
        insertSimpleTrigger(UUID.randomUUID().toString(), "booking-expiry", "booking-expiry", "booking");
        insertSimpleTrigger(UUID.randomUUID().toString(), "booking-expiry", "booking-expiry", "booking");
        insertSimpleTrigger("booking-expiry-scan", "recurring", "booking-expiry-scan", "recurring");

        flyway("latest").migrate();

        assertThat(jdbc.queryForObject(
                        "select count(*) from qrtz_triggers where trigger_group = 'booking-expiry'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from qrtz_simple_triggers where trigger_group = 'booking-expiry'",
                        Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from qrtz_job_details where job_name = 'booking-expiry'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from qrtz_triggers t join qrtz_simple_triggers s"
                                + " using (sched_name, trigger_name, trigger_group)"
                                + " where t.trigger_name = 'booking-expiry-scan' and t.job_name = 'booking-expiry-scan'",
                        Integer.class))
                .as("taramanın tetiği kalır")
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from qrtz_job_details where job_name = 'booking-expiry-scan'", Integer.class))
                .isEqualTo(1);
    }

    private Integer contactColumns() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "select count(*) from information_schema.columns where table_name like 'booking%'"
                        + " and column_name like 'contact_%'",
                Integer.class));
    }

    /** Diskteki satırlarda aranır: kaldırılan sütunun değeri sorguda görünmez ama satırın içinde kalabilir. */
    private boolean storedOnDisk(String table, String text) {
        jdbc.execute("create extension if not exists pageinspect");
        // Güncellemenin bıraktığı ölü satırları temizler; yalnızca yaşayan satırlar kalır.
        jdbc.execute("vacuum " + table);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                  select from generate_series(0, pg_relation_size(?::regclass) / 8192 - 1) page,
                              heap_page_items(get_raw_page(?, page::int)) item
                   where position(convert_to(?, 'UTF8') in item.t_data) > 0)""", Boolean.class, table, table, text));
    }

    private void createQuartzTables() {
        jdbc.execute("""
                create table qrtz_job_details (
                  sched_name varchar(120) not null, job_name varchar(200) not null, job_group varchar(200) not null,
                  description varchar(250), job_class_name varchar(250) not null, is_durable bool not null,
                  is_nonconcurrent bool not null, is_update_data bool not null, requests_recovery bool not null,
                  job_data bytea, primary key (sched_name, job_name, job_group))""");
        jdbc.execute("""
                create table qrtz_triggers (
                  sched_name varchar(120) not null, trigger_name varchar(200) not null, trigger_group varchar(200) not null,
                  job_name varchar(200) not null, job_group varchar(200) not null, description varchar(250),
                  next_fire_time bigint, prev_fire_time bigint, priority integer, trigger_state varchar(16) not null,
                  trigger_type varchar(8) not null, start_time bigint not null, end_time bigint, calendar_name varchar(200),
                  misfire_instr smallint, job_data bytea, primary key (sched_name, trigger_name, trigger_group),
                  foreign key (sched_name, job_name, job_group) references qrtz_job_details (sched_name, job_name, job_group))""");
        jdbc.execute("""
                create table qrtz_simple_triggers (
                  sched_name varchar(120) not null, trigger_name varchar(200) not null, trigger_group varchar(200) not null,
                  repeat_count bigint not null, repeat_interval bigint not null, times_triggered bigint not null,
                  primary key (sched_name, trigger_name, trigger_group),
                  foreign key (sched_name, trigger_name, trigger_group)
                    references qrtz_triggers (sched_name, trigger_name, trigger_group))""");
    }

    private void insertJob(String name, String group, String className) {
        jdbc.update(
                "insert into qrtz_job_details (sched_name, job_name, job_group, job_class_name, is_durable,"
                        + " is_nonconcurrent, is_update_data, requests_recovery)"
                        + " values ('booking', ?, ?, ?, true, false, false, true)",
                name,
                group,
                className);
    }

    private void insertSimpleTrigger(String name, String group, String jobName, String jobGroup) {
        jdbc.update(
                "insert into qrtz_triggers (sched_name, trigger_name, trigger_group, job_name, job_group, trigger_state,"
                        + " trigger_type, start_time) values ('booking', ?, ?, ?, ?, 'WAITING', 'SIMPLE', 0)",
                name,
                group,
                jobName,
                jobGroup);
        jdbc.update(
                "insert into qrtz_simple_triggers (sched_name, trigger_name, trigger_group, repeat_count,"
                        + " repeat_interval, times_triggered) values ('booking', ?, ?, 0, 0, 0)",
                name,
                group);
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
