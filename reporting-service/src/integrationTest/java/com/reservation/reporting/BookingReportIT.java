package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationClickHouse;
import com.reservation.platform.test.ReservationKeycloak;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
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
 * Rezervasyon listesi, uçtan uca (ADR-0081): gerçek sunucu, Keycloak, ClickHouse. Satırları test şemanın sahibiyle
 * doğrudan yazar; her test boş tabloyla başlar. Dinleyiciler kapalı: başka bir testin yayınladığı olay tabloya
 * düşmesin (besleme {@code ReadModelIngestIT}'te).
 */
// Önbellek kapalı (ADR-0085): testler aynı raporu veri değiştikten sonra yeniden okur; önbellek ReportCacheIT'te.
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"spring.kafka.listener.auto-startup=false", "reporting.cache.ttl=1ms"})
@AutoConfigureRestTestClient
class BookingReportIT {

    private static final Instant FROM = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-31T00:00:00Z");

    record Price(double amount, String currency) {}

    record Item(
            String bookingId,
            String providerId,
            String status,
            String allocation,
            @Nullable String eventId,
            @Nullable String section,
            @Nullable String resourceId,
            Price price,
            Instant createdAt,
            Instant expiresAt,
            Instant updatedAt) {}

    record Page(
            List<Item> items,
            @Nullable String next,
            @Nullable Instant asOf) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String zeynep = ReservationKeycloak.accessToken("zeynep");
    final String ada = ReservationKeycloak.accessToken("ada");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID orhanId = ReservationKeycloak.subject(orhan);
    final UUID zeynepId = ReservationKeycloak.subject(zeynep);

    @BeforeEach
    void emptyReadModel() throws SQLException {
        owner("TRUNCATE TABLE booking_current");
        owner("TRUNCATE TABLE ingest_watermark");
    }

    @Test
    void aProviderSeesOnlyItsOwnBookings() throws SQLException {
        UUID first = insert(orhanId, "CONFIRMED", FROM.plusSeconds(10), 1);
        UUID second = insert(orhanId, "PENDING_PAYMENT", FROM.plusSeconds(20), 1);
        insert(zeynepId, "CONFIRMED", FROM.plusSeconds(15), 1);

        Page page = page(orhan, uri -> uri);

        assertThat(page.items()).extracting(Item::bookingId).containsExactly(first.toString(), second.toString());
        assertThat(page.items()).extracting(Item::providerId).containsOnly(orhanId.toString());
        assertThat(page.next()).isNull();
    }

    @Test
    void aProviderMayNameItselfButNotAnotherProvider() throws SQLException {
        insert(orhanId, "CONFIRMED", FROM.plusSeconds(10), 1);

        assertThat(page(orhan, uri -> uri.queryParam("providerId", orhanId)).items())
                .hasSize(1);
        expectError(orhan, uri -> uri.queryParam("providerId", zeynepId), 403, "RPT-BUS-0001");
    }

    @Test
    void anAdminSeesEveryoneOrTheProviderItNames() throws SQLException {
        insert(orhanId, "CONFIRMED", FROM.plusSeconds(10), 1);
        UUID zeyneps = insert(zeynepId, "CONFIRMED", FROM.plusSeconds(15), 1);

        assertThat(page(ada, uri -> uri).items()).hasSize(2);
        assertThat(page(ada, uri -> uri.queryParam("providerId", zeynepId)).items())
                .extracting(Item::bookingId)
                .containsExactly(zeyneps.toString());
    }

    @Test
    void aCustomerIsForbidden() {
        expectError(ayse, uri -> uri, 403, "PLT-SEC-0002");
    }

    /**
     * Aynı rezervasyonun iki sürümü ayrı parçalarda, henüz birleşmemiş: liste tek satır görür, durum süzgeci son sürüme
     * uygulanır ({@code FINAL}). Eski sürümün durumu ({@code PENDING_PAYMENT}) aranınca rezervasyon gelmez.
     */
    @Test
    void theLatestVersionWinsBeforeTheMerge() throws SQLException {
        UUID booking = UUID.randomUUID();
        insert(booking, orhanId, "PENDING_PAYMENT", FROM.plusSeconds(10), 1);
        insert(booking, orhanId, "CONFIRMED", FROM.plusSeconds(10), 2);

        assertThat(page(orhan, uri -> uri).items()).singleElement().satisfies(item -> {
            assertThat(item.bookingId()).isEqualTo(booking.toString());
            assertThat(item.status()).isEqualTo("CONFIRMED");
        });
        assertThat(page(orhan, uri -> uri.queryParam("status", "PENDING_PAYMENT"))
                        .items())
                .isEmpty();
        assertThat(page(orhan, uri -> uri.queryParam("status", "CONFIRMED")).items())
                .hasSize(1);
    }

    @Test
    void pagesFollowTheCursorInCreationOrder() throws SQLException {
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            expected.add(insert(orhanId, "CONFIRMED", FROM.plusSeconds(100 - 10L * i), 1)
                    .toString());
        }
        expected = expected.reversed();

        List<String> seen = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        String cursor = null;
        do {
            String after = cursor;
            Page page = page(orhan, uri -> {
                uri.queryParam("size", 2);
                return after == null ? uri : uri.queryParam("cursor", after);
            });
            page.items().forEach(item -> seen.add(item.bookingId()));
            sizes.add(page.items().size());
            cursor = page.next();
        } while (cursor != null && sizes.size() < 10);

        assertThat(sizes).containsExactly(2, 2, 1);
        assertThat(seen).containsExactlyElementsOf(expected);
    }

    @Test
    void thePeriodIncludesItsStartAndExcludesItsEnd() throws SQLException {
        UUID atStart = insert(orhanId, "CONFIRMED", FROM, 1);
        insert(orhanId, "CONFIRMED", TO, 1);
        insert(orhanId, "CONFIRMED", FROM.minusMillis(1), 1);

        assertThat(page(orhan, uri -> uri).items()).extracting(Item::bookingId).containsExactly(atStart.toString());
    }

    /**
     * {@code asOf} tüketicinin su seviyesi (ADR-0082): booking kaynağının en yeni yazılmış olayı, kapsamdan bağımsız.
     * Ödemenin su seviyesi rezervasyon listesine girmez; birleşmemiş iki satırda {@code max} en yenisini verir.
     */
    @Test
    void asOfIsTheBookingWatermark() throws SQLException {
        assertThat(page(orhan, uri -> uri).asOf()).isNull();

        watermark("BOOKING", FROM.plusSeconds(10));
        watermark("BOOKING", FROM.plusSeconds(500));
        watermark("PAYMENT", FROM.plusSeconds(900));

        assertThat(page(orhan, uri -> uri).asOf()).isEqualTo(FROM.plusSeconds(500));
    }

    @Test
    void theRowCarriesTheAllocationAndThePrice() throws SQLException {
        UUID booking = insert(orhanId, "CONFIRMED", FROM.plusSeconds(10), 1);

        assertThat(page(orhan, uri -> uri).items()).singleElement().satisfies(item -> {
            assertThat(item.bookingId()).isEqualTo(booking.toString());
            assertThat(item.allocation()).isEqualTo("QUANTITY");
            assertThat(item.eventId()).isNotNull();
            assertThat(item.section()).isEqualTo("A");
            assertThat(item.resourceId()).isNull();
            assertThat(item.price()).isEqualTo(new Price(750.00, "TRY"));
            assertThat(item.createdAt()).isEqualTo(FROM.plusSeconds(10));
            assertThat(item.expiresAt()).isEqualTo(FROM.plusSeconds(10).plus(Duration.ofMinutes(10)));
            assertThat(item.updatedAt()).isEqualTo(updatedAt(FROM.plusSeconds(10)));
        });
    }

    @Test
    void limitsAreChecked() {
        expectError(orhan, uri -> uri.queryParam("size", 501), 400, "PLT-VAL-0001");
        expectError(orhan, uri -> uri.queryParam("cursor", "not-a-cursor"), 400, "RPT-VAL-0003");
        expectError(orhan, uri -> uri.replaceQueryParam("to", FROM.plus(Duration.ofDays(367))), 400, "RPT-VAL-0002");
        expectError(orhan, uri -> uri.replaceQueryParam("to", FROM), 400, "RPT-VAL-0001");
        expectError(orhan, uri -> uri.replaceQueryParam("from"), 400, "PLT-VAL-0002");
    }

    private Page page(String token, UnaryOperator<UriBuilder> query) {
        return Objects.requireNonNull(client.get()
                .uri(uri -> query.apply(bookings(uri)).build())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Page.class)
                .returnResult()
                .getResponseBody());
    }

    private void expectError(String token, UnaryOperator<UriBuilder> query, int status, String code) {
        client.get()
                .uri(uri -> query.apply(bookings(uri)).build())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    private static UriBuilder bookings(UriBuilder uri) {
        return uri.path("/api/v1/reports/bookings").queryParam("from", FROM).queryParam("to", TO);
    }

    private static Instant updatedAt(Instant createdAt) {
        return createdAt.plusSeconds(30);
    }

    private static UUID insert(UUID provider, String status, Instant createdAt, int version) throws SQLException {
        return insert(UUID.randomUUID(), provider, status, createdAt, version);
    }

    /** Bir satır, ayrı bir INSERT'le: her INSERT ayrı bir parça, birleşme hemen olmaz. */
    private static UUID insert(UUID booking, UUID provider, String status, Instant createdAt, int version)
            throws SQLException {
        owner("INSERT INTO booking_current VALUES (toUUID('" + provider + "'), toUUID('" + booking + "'), '" + status
                + "', 'QUANTITY', toUUID('" + UUID.randomUUID() + "'), 'A', NULL, 750.00, 'TRY', "
                + millis(createdAt) + ", " + millis(createdAt.plus(Duration.ofMinutes(10))) + ", "
                + millis(updatedAt(createdAt)) + ", " + version + ")");
        return booking;
    }

    private static void watermark(String source, Instant latest) throws SQLException {
        owner("INSERT INTO ingest_watermark (source, occurred_at) VALUES ('" + source + "', " + millis(latest) + ")");
    }

    private static String millis(Instant instant) {
        return "fromUnixTimestamp64Milli(" + instant.toEpochMilli() + ", 'UTC')";
    }

    private static void owner(String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.OWNER);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
