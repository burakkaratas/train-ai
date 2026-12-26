package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationClickHouse;
import com.reservation.platform.test.ReservationKeycloak;
import java.net.URI;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.util.UriBuilder;

/**
 * Gelir, doluluk ve huni, uçtan uca (ADR-0083): gerçek sunucu, Keycloak, ClickHouse ve göçlerin görünümleri. Satırları
 * test şemanın sahibiyle doğrudan yazar, refreshable görünümü yöneticiyle yeniler ({@code SYSTEM REFRESH VIEW} sahibin
 * yetkisinde yok). Veri testleri yönetici olarak rastgele bir sağlayıcıyı seçer: tablolar boşaltılmaz, başka testin
 * satırı sayılmaz. Dinleyiciler kapalı (besleme {@code ReadModelIngestIT}'te).
 */
// Önbellek kapalı (ADR-0085): testler aynı raporu veri değiştikten sonra yeniden okur; önbellek ReportCacheIT'te.
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"spring.kafka.listener.auto-startup=false", "reporting.cache.ttl=1ms"})
@AutoConfigureRestTestClient
class AnalyticsReportIT {

    static final LocalDate DAY = LocalDate.parse("2026-12-24");
    static final Instant MIDNIGHT = Instant.parse("2026-12-24T00:00:00Z");

    record RevenueDay(LocalDate day, String currency, double net, long captured, long refunded) {}

    record Revenue(List<RevenueDay> days, @Nullable Instant asOf) {}

    record Section(String section, boolean numbered, long capacity, long sold, double ratio) {}

    record Occupancy(
            String eventId,
            String resourceId,
            Instant startsAt,
            List<Section> sections,
            @Nullable Instant asOf) {}

    record ResourceOccupancy(
            String resourceId,
            Instant from,
            Instant to,
            long bookedMinutes,
            long totalMinutes,
            double ratio,
            @Nullable Instant asOf) {}

    record Step(String status, long bookings) {}

    record Funnel(List<Step> steps, @Nullable Instant asOf) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    final String ada = ReservationKeycloak.accessToken("ada");
    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID orhanId = ReservationKeycloak.subject(orhan);
    final UUID zeynepId = ReservationKeycloak.subject(ReservationKeycloak.accessToken("zeynep"));
    final UUID provider = UUID.randomUUID();

    /** Birleştirmeyi yenilemeden önce yapan sunucu tekrarı silerdi: test tekrarın sayılmadığını sınar, birleştirmeyi değil. */
    static final List<String> MERGED =
            List.of("fact_payment", "fact_sale", "dim_event", "dim_resource_section", "fact_booking_status_change");

    @BeforeEach
    void stopMerges() throws SQLException {
        for (String table : MERGED) {
            admin("SYSTEM STOP MERGES " + ReservationClickHouse.DATABASE + "." + table);
        }
    }

    @AfterEach
    void startMerges() throws SQLException {
        for (String table : MERGED) {
            admin("SYSTEM START MERGES " + ReservationClickHouse.DATABASE + "." + table);
        }
    }

    /**
     * Net gelir alınan eksi iade, gün ve para birimi başına. Aynı tahsilat iki kez yazıldı (yeniden yayın, ayrı
     * parçalar, birleşmemiş): bir kez sayılır. Artımlı bir MV her INSERT'i ayrı toplardı (960); refreshable MV
     * {@code FINAL}'lı sorguyu baştan koşar (Kır ve gör 12).
     */
    @Test
    void revenueIsCapturedMinusRefundedAndARepublishedPaymentCountsOnce() throws SQLException {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        payment(first, 1, "CAPTURED", "480.00", "TRY", MIDNIGHT.plusSeconds(3600));
        payment(first, 1, "CAPTURED", "480.00", "TRY", MIDNIGHT.plusSeconds(3600));
        payment(second, 1, "CAPTURED", "300.00", "TRY", MIDNIGHT.plusSeconds(7200));
        payment(second, 2, "REFUNDED", "300.00", "TRY", MIDNIGHT.plusSeconds(86_400 + 60));
        payment(UUID.randomUUID(), 1, "CAPTURED", "25.00", "EUR", MIDNIGHT.plusSeconds(60));
        payment(UUID.randomUUID(), 1, "DECLINED", "999.00", "TRY", MIDNIGHT.plusSeconds(60));
        watermark("PAYMENT", MIDNIGHT.plusSeconds(86_400 + 60));
        refresh("revenue_daily_refresh");

        Revenue revenue =
                get(ada, uri -> days(uri.path("/api/v1/reports/revenue"), DAY, DAY.plusDays(2)), Revenue.class);

        assertThat(revenue.days())
                .containsExactly(
                        new RevenueDay(DAY, "EUR", 25.00, 1, 0),
                        new RevenueDay(DAY, "TRY", 780.00, 2, 0),
                        new RevenueDay(DAY.plusDays(1), "TRY", -300.00, 0, 1));
        assertThat(revenue.asOf()).isAfterOrEqualTo(MIDNIGHT.plusSeconds(86_400 + 60));
        assertThat(get(
                                ada,
                                uri -> days(uri.path("/api/v1/reports/revenue"), DAY.plusDays(1), DAY.plusDays(2)),
                                Revenue.class)
                        .days())
                .extracting(RevenueDay::day)
                .containsOnly(DAY.plusDays(1));
    }

    /**
     * Doluluk bölüm başına satılan / kapasite. Aynı satış iki kez yazıldı: bir kez sayılır. Etkinlik iptal edilince
     * (yeni sürüm) yenilemeden sonra rapordan düşer: artımlı MV dim_event'teki değişikliği görmezdi (Kır ve gör 11).
     */
    @Test
    void occupancyIsSoldOverCapacityAndACancelledEventLeavesTheReport() throws SQLException {
        UUID resource = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        section(resource, "A", 3, true);
        section(resource, "FLOOR", 500, false);
        event(event, resource, "PUBLISHED", 1);
        UUID slots = UUID.randomUUID();
        sale(slots, "A", 2, event, null, null, null);
        sale(slots, "A", 2, event, null, null, null);
        sale(UUID.randomUUID(), "FLOOR", 120, event, null, null, null);
        refresh("occupancy_event_refresh");

        Occupancy occupancy = get(ada, uri -> occupancy(uri, event), Occupancy.class);

        assertThat(occupancy.resourceId()).isEqualTo(resource.toString());
        assertThat(occupancy.startsAt()).isEqualTo(MIDNIGHT.plusSeconds(19 * 3600));
        assertThat(occupancy.sections())
                .containsExactly(
                        new Section("A", true, 3, 2, 2.0 / 3), new Section("FLOOR", false, 500, 120, 120.0 / 500));

        event(event, resource, "CANCELLED", 2);
        refresh("occupancy_event_refresh");

        expectError(ada, uri -> occupancy(uri, event), 404, "RPT-BUS-0002");
    }

    @Test
    void aSectionWithoutSalesIsEmptyAndADraftIsNotInTheReport() throws SQLException {
        UUID resource = UUID.randomUUID();
        UUID published = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        section(resource, "FLOOR", 500, false);
        event(published, resource, "PUBLISHED", 1);
        event(draft, resource, "DRAFT", 1);
        refresh("occupancy_event_refresh");

        assertThat(get(ada, uri -> occupancy(uri, published), Occupancy.class).sections())
                .containsExactly(new Section("FLOOR", false, 500, 0, 0));
        expectError(ada, uri -> occupancy(uri, draft), 404, "RPT-BUS-0002");
    }

    /**
     * Kaynağın doluluğu: satılan aralıkların döneme düşen dakikaları. Dönemin başını ya da sonunu aşan kiralamanın
     * yalnızca dönemdeki parçası sayılır (iki uçta 60'ar dakika); dönemin dışındaki ve başka kaynağın satışı sayılmaz.
     */
    @Test
    void aResourceIsBookedForTheMinutesInsideThePeriod() throws SQLException {
        UUID resource = UUID.randomUUID();
        rental(resource, MIDNIGHT.plusSeconds(18 * 3600), MIDNIGHT.plusSeconds(20 * 3600));
        rental(resource, MIDNIGHT.plusSeconds(23 * 3600), MIDNIGHT.plusSeconds(25 * 3600 + 1800));
        rental(resource, MIDNIGHT.minusSeconds(3600), MIDNIGHT.plusSeconds(3600));
        rental(resource, MIDNIGHT.minusSeconds(7200), MIDNIGHT.minusSeconds(3600));
        rental(UUID.randomUUID(), MIDNIGHT.plusSeconds(3600), MIDNIGHT.plusSeconds(7200));

        ResourceOccupancy occupancy = get(
                ada,
                uri -> provider(uri.path("/api/v1/reports/occupancy/resources/{id}")
                                .queryParam("from", MIDNIGHT)
                                .queryParam("to", MIDNIGHT.plusSeconds(86_400)))
                        .build(resource),
                ResourceOccupancy.class);

        assertThat(occupancy.bookedMinutes()).isEqualTo(240);
        assertThat(occupancy.totalMinutes()).isEqualTo(1440);
        assertThat(occupancy.ratio()).isEqualTo(240.0 / 1440);
    }

    /**
     * Huni: durum başına o duruma geçen ayrı rezervasyonlar, artımlı MV'den. Aynı geçiş iki kez yazıldı (yeniden
     * yayın) ve yeniden açılan rezervasyon iki kez PENDING_PAYMENT'a geçti: ikisi de bir sayılır. Onaylanan sonra iptal edildi
     * (ADR-0094): huni onu her durumda bir kez sayar.
     */
    @Test
    void theFunnelCountsEveryBookingOncePerStatus() throws SQLException {
        UUID confirmed = UUID.randomUUID();
        UUID reopened = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        transition(confirmed, 1, "PENDING_PAYMENT", 10);
        transition(confirmed, 2, "PAYING", 20);
        transition(confirmed, 2, "PAYING", 20);
        transition(confirmed, 3, "CONFIRMED", 30);
        transition(confirmed, 4, "CANCELLING", 40);
        transition(confirmed, 5, "CANCELLED", 50);
        transition(reopened, 1, "PENDING_PAYMENT", 11);
        transition(reopened, 2, "PAYING", 21);
        transition(reopened, 3, "PENDING_PAYMENT", 86_400 + 5);
        transition(expired, 1, "PENDING_PAYMENT", 12);
        transition(expired, 2, "EXPIRED", 612);
        transition(UUID.randomUUID(), 1, "PENDING_PAYMENT", 2 * 86_400 + 1);

        Funnel funnel = get(ada, uri -> days(uri.path("/api/v1/reports/funnel"), DAY, DAY.plusDays(2)), Funnel.class);

        assertThat(funnel.steps())
                .containsExactly(
                        new Step("PENDING_PAYMENT", 3),
                        new Step("PAYING", 2),
                        new Step("CONFIRMED", 1),
                        new Step("FAILED", 0),
                        new Step("EXPIRED", 1),
                        new Step("CANCELLING", 1),
                        new Step("CANCELLED", 1));
    }

    /** Kapsam rezervasyon listesindeki gibi (ADR-0081): sağlayıcı yalnızca kendini, müşteri hiçbirini. */
    @Test
    void theScopeIsTheBookingReportsScope() throws SQLException {
        UUID orhans = UUID.randomUUID();
        payment(orhanId, orhans, 1, "CAPTURED", "100.00", "TRY", MIDNIGHT.plusSeconds(60));
        payment(zeynepId, UUID.randomUUID(), 1, "CAPTURED", "900.00", "TRY", MIDNIGHT.plusSeconds(60));
        refresh("revenue_daily_refresh");

        assertThat(get(
                                orhan,
                                uri -> plainDays(uri.path("/api/v1/reports/revenue"))
                                        .build(),
                                Revenue.class)
                        .days())
                .singleElement()
                .extracting(RevenueDay::net)
                .isEqualTo(100.00);
        expectError(
                orhan,
                uri -> plainDays(uri.path("/api/v1/reports/funnel"))
                        .queryParam("providerId", zeynepId)
                        .build(),
                403,
                "RPT-BUS-0001");
        expectError(ayse, uri -> plainDays(uri.path("/api/v1/reports/revenue")).build(), 403, "PLT-SEC-0002");
        expectError(
                ayse,
                uri -> uri.path("/api/v1/reports/occupancy/events/{id}").build(UUID.randomUUID()),
                403,
                "PLT-SEC-0002");
    }

    @Test
    void limitsAreChecked() {
        expectError(
                ada,
                uri -> uri.path("/api/v1/reports/revenue")
                        .queryParam("from", DAY)
                        .queryParam("to", DAY)
                        .build(),
                400,
                "RPT-VAL-0001");
        expectError(
                ada,
                uri -> uri.path("/api/v1/reports/funnel")
                        .queryParam("from", DAY)
                        .queryParam("to", DAY.plusDays(367))
                        .build(),
                400,
                "RPT-VAL-0002");
        expectError(
                ada,
                uri -> uri.path("/api/v1/reports/revenue")
                        .queryParam("from", "24.12.2026")
                        .queryParam("to", DAY)
                        .build(),
                400,
                "PLT-VAL-0002");
        expectError(
                ada,
                uri -> uri.path("/api/v1/reports/occupancy/resources/{id}")
                        .queryParam("from", MIDNIGHT)
                        .queryParam("to", MIDNIGHT)
                        .build(UUID.randomUUID()),
                400,
                "RPT-VAL-0001");
    }

    private URI occupancy(UriBuilder uri, UUID event) {
        return provider(uri.path("/api/v1/reports/occupancy/events/{id}")).build(event);
    }

    private URI days(UriBuilder uri, LocalDate from, LocalDate to) {
        return provider(uri.queryParam("from", from).queryParam("to", to)).build();
    }

    private static UriBuilder plainDays(UriBuilder uri) {
        return uri.queryParam("from", DAY).queryParam("to", DAY.plusDays(1));
    }

    private UriBuilder provider(UriBuilder uri) {
        return uri.queryParam("providerId", provider);
    }

    private <T> T get(String token, Function<UriBuilder, URI> uri, Class<T> type) {
        return Objects.requireNonNull(client.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private void expectError(String token, Function<UriBuilder, URI> uri, int status, String code) {
        client.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    private void payment(UUID payment, long version, String outcome, String amount, String currency, Instant at)
            throws SQLException {
        payment(provider, payment, version, outcome, amount, currency, at);
    }

    /** Bir satır, ayrı bir INSERT'le: her INSERT ayrı bir parça, birleştirme test boyunca durur. */
    private static void payment(
            UUID provider, UUID payment, long version, String outcome, String amount, String currency, Instant at)
            throws SQLException {
        String signed = outcome.equals("REFUNDED") ? "-" + amount : outcome.equals("CAPTURED") ? amount : "0";
        owner("INSERT INTO fact_payment VALUES (" + uuid(provider) + ", " + millis(at) + ", " + uuid(payment) + ", "
                + version + ", " + uuid(UUID.randomUUID()) + ", '" + outcome + "', " + amount + ", " + signed + ", '"
                + currency + "', NULL, " + uuid(UUID.randomUUID()) + ")");
    }

    private void section(UUID resource, String section, int capacity, boolean numbered) throws SQLException {
        owner("INSERT INTO dim_resource_section VALUES (" + uuid(provider) + ", " + uuid(resource) + ", '" + section
                + "', " + capacity + ", " + numbered + ", " + millis(MIDNIGHT) + ", " + uuid(UUID.randomUUID()) + ")");
    }

    private void event(UUID event, UUID resource, String status, long version) throws SQLException {
        owner("INSERT INTO dim_event VALUES (" + uuid(provider) + ", " + uuid(event) + ", " + uuid(resource)
                + ", 'Konser', " + millis(MIDNIGHT.plusSeconds(19 * 3600)) + ", "
                + millis(MIDNIGHT.plusSeconds(22 * 3600)) + ", '" + status + "', " + version + ", "
                + millis(MIDNIGHT.plusSeconds(version)) + ", " + uuid(UUID.randomUUID()) + ")");
    }

    private void rental(UUID resource, Instant start, Instant end) throws SQLException {
        sale(UUID.randomUUID(), "", 0, null, resource, start, end);
    }

    private void sale(
            UUID booking,
            String section,
            int units,
            @Nullable UUID event,
            @Nullable UUID resource,
            @Nullable Instant start,
            @Nullable Instant end)
            throws SQLException {
        String allocation = resource != null ? "RANGE" : "QUANTITY";
        owner("INSERT INTO fact_sale VALUES (" + uuid(provider) + ", " + uuid(booking) + ", '" + section + "', "
                + millis(MIDNIGHT) + ", '" + allocation + "', " + uuidOrNull(event) + ", " + uuidOrNull(resource) + ", "
                + units + ", " + millisOrNull(start) + ", " + millisOrNull(end) + ", " + uuid(UUID.randomUUID()) + ")");
    }

    private void transition(UUID booking, long version, String status, long secondsAfterMidnight) throws SQLException {
        owner("INSERT INTO fact_booking_status_change VALUES (" + uuid(provider) + ", "
                + millis(MIDNIGHT.plusSeconds(secondsAfterMidnight)) + ", " + uuid(booking) + ", " + version + ", '"
                + status + "', 'SLOT', " + uuid(UUID.randomUUID()) + ")");
    }

    private static void watermark(String source, Instant latest) throws SQLException {
        owner("INSERT INTO ingest_watermark (source, occurred_at) VALUES ('" + source + "', " + millis(latest) + ")");
    }

    /**
     * Yenileme ve bitmesini bekleme: dakikalık zamanlamayı beklemeden, yöneticiyle. Görünüm refreshable değilse
     * (artımlı MV, Kır ve gör 11 ve 12) yenilenecek bir şey yok: test görünümün kendi sonucunu okur.
     */
    private static void refresh(String view) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.ADMIN);
                Statement statement = connection.createStatement()) {
            try (ResultSet refreshable =
                    statement.executeQuery("SELECT count() FROM system.view_refreshes WHERE database = '"
                            + ReservationClickHouse.DATABASE + "' AND view = '" + view + "'")) {
                refreshable.next();
                if (refreshable.getLong(1) == 0) {
                    return;
                }
            }
            statement.execute("SYSTEM REFRESH VIEW " + ReservationClickHouse.DATABASE + "." + view);
            statement.execute("SYSTEM WAIT VIEW " + ReservationClickHouse.DATABASE + "." + view);
        }
    }

    private static void admin(String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.ADMIN);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String uuid(UUID id) {
        return "toUUID('" + id + "')";
    }

    private static String uuidOrNull(@Nullable UUID id) {
        return id == null ? "NULL" : uuid(id);
    }

    private static String millis(Instant instant) {
        return "fromUnixTimestamp64Milli(" + instant.toEpochMilli() + ", 'UTC')";
    }

    private static String millisOrNull(@Nullable Instant instant) {
        return instant == null ? "NULL" : millis(instant);
    }

    private static void owner(String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.OWNER);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
