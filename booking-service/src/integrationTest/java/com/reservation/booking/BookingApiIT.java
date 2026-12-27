package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Rezervasyon, uçtan uca (ADR-0046): gerçek sunucu, Keycloak, PostgreSQL; inventory sahte ({@link FakeInventory}).
 *
 * <p>Port sabit ve önceden seçilir: inventory istemcisinin adresi (kendi adresi) uygulama açılırken bilinmeli.
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@AutoConfigureRestTestClient
@Import(FakeInventory.class)
class BookingApiIT {

    private static final int PORT = freePort();

    record Price(double amount, String currency) {}

    record Booking(
            String id,
            @Nullable String providerId,
            String kind,
            String holdId,
            @Nullable String eventId,
            @Nullable String section,
            @Nullable String resourceId,
            Price price,
            String status,
            Instant expiresAt) {}

    record Page(List<Booking> items, @Nullable String next) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add("spring.http.serviceclient.inventory.base-url", () -> "http://localhost:" + PORT);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    FakeInventory.Holds inventory;

    @Autowired
    JdbcClient jdbc;

    final String ayse = ReservationKeycloak.accessToken("ayse");
    final String john = ReservationKeycloak.accessToken("john");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final Instant expiresAt = Instant.now().plus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.MILLIS);
    final UUID event = UUID.randomUUID();

    /**
     * Slot tutmasına rezervasyon: fiyat ve bitiş inventory'den, booking kendi token'ıyla Ayşe adına sorar. Rezervasyon
     * adresinden okunur.
     */
    @Test
    void aSlotHoldIsBookedAtTheInventoryPrice() {
        UUID hold = inventory.held(ayseId, "1500.00", expiresAt);

        Booking booking = place(ayse, slot(hold))
                .expectStatus()
                .isCreated()
                .expectHeader()
                .value("Location", location -> assertThat(location).contains("/api/v1/bookings/"))
                .returnResult(Booking.class)
                .getResponseBody();

        assertThat(booking).isNotNull();
        assertThat(booking.kind()).isEqualTo("SLOT");
        assertThat(booking.holdId()).isEqualTo(hold.toString());
        assertThat(booking.eventId()).isEqualTo(event.toString());
        assertThat(booking.price()).isEqualTo(new Price(1500.0, "TRY"));
        assertThat(booking.status()).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.expiresAt()).isEqualTo(expiresAt);
        assertThat(inventory.caller(hold)).contains("booking-service");
        // Sağlayıcı tekliften (ADR-0057): yanıtta ve satırda.
        assertThat(booking.providerId()).isEqualTo(FakeInventory.PROVIDER.toString());
        assertThat(jdbc.sql("select provider_id from booking where id = ?::uuid")
                        .param(booking.id())
                        .query(UUID.class)
                        .single())
                .isEqualTo(FakeInventory.PROVIDER);
        assertThat(inventory.path(hold)).contains("events/" + event);
        assertThat(get(ayse, booking.id())
                        .expectStatus()
                        .isOk()
                        .returnResult(Booking.class)
                        .getResponseBody())
                .isEqualTo(booking);
    }

    /** Adet ve aralık tutmaları kendi adresleriyle sorulur. */
    @Test
    void quantityAndRangeHoldsAreAskedAtTheirOwnAddress() {
        UUID quantity = inventory.held(ayseId, "600.00", expiresAt);
        UUID range = inventory.held(ayseId, "800.00", expiresAt);
        UUID resource = UUID.randomUUID();

        place(ayse, Map.of("kind", "QUANTITY", "holdId", quantity, "eventId", event, "section", "SAHA"))
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.section")
                .isEqualTo("SAHA");
        place(ayse, Map.of("kind", "RANGE", "holdId", range, "resourceId", resource))
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.resourceId")
                .isEqualTo(resource.toString())
                .jsonPath("$.price.amount")
                .isEqualTo(800.0);

        assertThat(inventory.path(quantity)).contains("events/" + event + "/sections/SAHA");
        assertThat(inventory.path(range)).contains("resources/" + resource);
    }

    /** Ağ tekrarı ya da çift tıklama: aynı rezervasyon (200), inventory ikinci kez sorulmaz, tek satır. */
    @Test
    void aRepeatedRequestGetsTheSameBooking() {
        UUID hold = inventory.held(ayseId, "750.00", expiresAt);

        Booking first = place(ayse, slot(hold))
                .expectStatus()
                .isCreated()
                .returnResult(Booking.class)
                .getResponseBody();
        Booking again = place(ayse, slot(hold))
                .expectStatus()
                .isOk()
                .returnResult(Booking.class)
                .getResponseBody();

        assertThat(again).isEqualTo(first);
        assertThat(inventory.calls(hold)).isOne();
        assertThat(rows(hold)).isOne();
    }

    /** Aynı tutmanın 10 isteği aynı anda: bir rezervasyon; biri 201, gerisi 200 ve aynı kimlik. */
    @Test
    void concurrentRequestsForOneHoldMakeOneBooking() throws Exception {
        UUID hold = inventory.held(ayseId, "750.00", expiresAt);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Map.Entry<Integer, String>>> requests = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                requests.add(pool.submit(() -> {
                    start.await();
                    var result = place(ayse, slot(hold)).returnResult(Booking.class);
                    Booking body = result.getResponseBody();
                    return Map.entry(result.getStatus().value(), body == null ? "" : body.id());
                }));
            }
            start.countDown();
            for (Future<Map.Entry<Integer, String>> request : requests) {
                statuses.add(request.get().getKey());
                ids.add(request.get().getValue());
            }
        }

        assertThat(statuses).containsOnly(200, 201).containsOnlyOnce(201);
        assertThat(ids).containsOnly(ids.getFirst());
        assertThat(rows(hold)).isOne();
    }

    /**
     * Türün adresi eksikse ya da tür bilinmiyorsa inventory'ye gidilmez. {@code kind} hangi kaydın okunacağını seçer
     * (ADR-0071): eksik alan doğrulamada düşer, eksik ya da bilinmeyen tür gövdeyi okunamaz yapar.
     */
    @Test
    void eachKindNeedsItsOwnAddress() {
        UUID hold = inventory.held(ayseId, "750.00", expiresAt);

        expectError(place(ayse, Map.of("kind", "QUANTITY", "holdId", hold, "eventId", event)), 400, "PLT-VAL-0001");
        expectError(place(ayse, Map.of("kind", "RANGE", "holdId", hold, "eventId", event)), 400, "PLT-VAL-0001");
        expectError(
                place(ayse, Map.of("kind", "QUANTITY", "holdId", hold, "eventId", event, "section", "saha")),
                400,
                "BKG-VAL-0002");
        expectError(place(ayse, Map.of("holdId", hold, "eventId", event)), 400, "PLT-VAL-0002");
        expectError(place(ayse, Map.of("kind", "TABLE", "holdId", hold, "eventId", event)), 400, "PLT-VAL-0002");
        assertThat(inventory.calls(hold)).isZero();
    }

    /** Başka bir türün alanı yok sayılır (platformun JSON politikası: alan esnek); yanıtta türe ait olmayan alan yok. */
    @Test
    void aFieldOfAnotherKindIsIgnored() {
        UUID hold = inventory.held(ayseId, "750.00", expiresAt);

        place(ayse, Map.of("kind", "SLOT", "holdId", hold, "eventId", event, "resourceId", event))
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("SLOT")
                .jsonPath("$.eventId")
                .isEqualTo(event.toString())
                .jsonPath("$.resourceId")
                .doesNotExist()
                .jsonPath("$.section")
                .doesNotExist();
    }

    /** Başkasının tutması "yok"; başkasının rezervasyonu olan tutma da. Hiçbir şey yazılmaz. */
    @Test
    void someoneElsesHoldIsNotFound() {
        UUID hold = inventory.held(ayseId, "750.00", expiresAt);

        expectError(place(john, slot(hold)), 404, "BKG-BUS-0001");
        assertThat(rows(hold)).isZero();

        place(ayse, slot(hold)).expectStatus().isCreated();
        expectError(place(john, slot(hold)), 404, "BKG-BUS-0001");
        expectError(
                place(ayse, Map.of("kind", "SLOT", "holdId", hold, "eventId", UUID.randomUUID())), 404, "BKG-BUS-0001");
    }

    /** inventory'nin bilinen kodları booking'in kararına çevrilir; bilinmeyen kod ve yavaş inventory 502. */
    @Test
    void inventoryErrorsBecomeBookingDecisions() {
        expectError(place(ayse, slot(inventory.failing(404, "INV-BUS-0001"))), 404, "BKG-BUS-0001");
        expectError(place(ayse, slot(inventory.failing(409, "INV-BUS-0019"))), 409, "BKG-BUS-0002");
        // Yanlış bir yol yüzünden 404: "tutmanız yok" denmez.
        expectError(place(ayse, slot(inventory.failing(404, "PLT-API-0404"))), 502, "PLT-API-0002");
        expectError(place(ayse, slot(inventory.failing(500, "INV-SYS-0001"))), 502, "PLT-API-0002");
    }

    /**
     * Yavaş inventory beklenmez: her deneme platformun okuma zaman aşımında (2 saniye) kesilir, ulaşılamama iki kez
     * yeniden denenir (ADR-0069), sonra 502 ve rezervasyon yok.
     */
    @Test
    void aSlowInventoryIsNotWaitedFor() {
        UUID hold = inventory.slow(ayseId);
        long start = System.nanoTime();

        expectError(place(ayse, slot(hold)), 502, "PLT-API-0001");

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isLessThan(Duration.ofMillis(FakeInventory.RETRY_BUDGET_MILLIS));
        assertThat(rows(hold)).isZero();
    }

    /** Müşteri yalnızca kendi rezervasyonlarını görür, eskiden yeniye, sayfa sayfa. */
    @Test
    void customersSeeOnlyTheirOwnBookings() {
        String zeynep = ReservationKeycloak.accessToken("zeynep");
        UUID zeynepId = ReservationKeycloak.subject(zeynep);
        List<String> placed = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Booking booking = place(zeynep, slot(inventory.held(zeynepId, "100.00", expiresAt)))
                    .expectStatus()
                    .isCreated()
                    .returnResult(Booking.class)
                    .getResponseBody();
            assertThat(booking).isNotNull();
            placed.add(booking.id());
        }

        Page first = list(zeynep, "?limit=2");
        assertThat(first.items()).extracting(Booking::id).containsExactlyElementsOf(placed.subList(0, 2));
        assertThat(first.next()).isEqualTo(placed.get(1));
        Page second = list(zeynep, "?limit=2&after=" + first.next());
        assertThat(second.items()).extracting(Booking::id).containsExactly(placed.get(2));
        assertThat(second.next()).isNull();

        // Yeniden eskiye (ADR-0099): aynı imleç, ters sıra.
        Page newest = list(zeynep, "?limit=2&newestFirst=true");
        assertThat(newest.items()).extracting(Booking::id).containsExactly(placed.get(2), placed.get(1));
        Page oldest = list(zeynep, "?limit=2&newestFirst=true&after=" + newest.next());
        assertThat(oldest.items()).extracting(Booking::id).containsExactly(placed.get(0));
        assertThat(oldest.next()).isNull();

        expectError(get(john, placed.getFirst()), 404, "BKG-BUS-0003");
        assertThat(list(john, "?limit=100").items()).extracting(Booking::id).doesNotContainAnyElementsOf(placed);
        expectError(
                client.get()
                        .uri("/api/v1/bookings?limit=101")
                        .headers(headers -> headers.setBearerAuth(zeynep))
                        .exchange(),
                400,
                "PLT-VAL-0001");
    }

    /** İçerik (ADR-0099) teklifle gelir, saklanır ve her türde kendi alanıyla okunur; eski teklifte boş kalır. */
    @Test
    void whatWasBookedIsKeptWithTheBooking() {
        Instant from = Instant.parse("2027-01-10T10:00:00Z");
        Instant to = Instant.parse("2027-01-10T12:00:00Z");
        UUID slots = inventory.held(
                ayseId, "1.00", expiresAt, List.of(new FakeInventory.Slot("A", "1", 3)), null, null, null);
        UUID quantity = inventory.held(ayseId, "1.00", expiresAt, null, 3, null, null);
        UUID range = inventory.held(ayseId, "1.00", expiresAt, null, null, from, to);

        String slotBooking = placedId(slot(slots));
        String quantityBooking =
                placedId(Map.of("kind", "QUANTITY", "holdId", quantity, "eventId", event, "section", "SAHA"));
        String rangeBooking = placedId(Map.of("kind", "RANGE", "holdId", range, "resourceId", UUID.randomUUID()));
        String unknown = placedId(slot(inventory.held(ayseId, "1.00", expiresAt)));

        get(ayse, slotBooking)
                .expectBody()
                .jsonPath("$.slots[0].section")
                .isEqualTo("A")
                .jsonPath("$.slots[0].row")
                .isEqualTo("1")
                .jsonPath("$.slots[0].number")
                .isEqualTo(3);
        get(ayse, quantityBooking).expectBody().jsonPath("$.quantity").isEqualTo(3);
        get(ayse, rangeBooking)
                .expectBody()
                .jsonPath("$.from")
                .isEqualTo(from.toString())
                .jsonPath("$.to")
                .isEqualTo(to.toString());
        get(ayse, unknown)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.slots")
                .isEmpty();
    }

    private String placedId(Map<String, Object> body) {
        Booking booking = place(ayse, body)
                .expectStatus()
                .isCreated()
                .returnResult(Booking.class)
                .getResponseBody();
        assertThat(booking).isNotNull();
        return booking.id();
    }

    /** Tutmanın süresi dolunca rezervasyon EXPIRED görünür; satır değişmez, durum okurken hesaplanır. */
    @Test
    void aBookingWhoseHoldExpiredShowsAsExpired() {
        UUID hold = inventory.held(ayseId, "750.00", expiresAt);
        Booking booking = place(ayse, slot(hold))
                .expectStatus()
                .isCreated()
                .returnResult(Booking.class)
                .getResponseBody();
        assertThat(booking).isNotNull();

        jdbc.sql("update booking set expires_at = now() - interval '1 second' where hold_id = :hold")
                .param("hold", hold)
                .update();

        get(ayse, booking.id())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("EXPIRED");
        assertThat(jdbc.sql("select status from booking where hold_id = :hold")
                        .param("hold", hold)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING_PAYMENT");
    }

    private Map<String, Object> slot(UUID hold) {
        Map<String, Object> body = new HashMap<>();
        body.put("kind", "SLOT");
        body.put("holdId", hold);
        body.put("eventId", event);
        return body;
    }

    private RestTestClient.ResponseSpec place(String token, Map<String, Object> body) {
        return client.post()
                .uri("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private RestTestClient.ResponseSpec get(String token, String id) {
        return client.get()
                .uri("/api/v1/bookings/{id}", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private Page list(String token, String query) {
        Page page = client.get()
                .uri("/api/v1/bookings" + query)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Page.class)
                .getResponseBody();
        assertThat(page).isNotNull();
        return page;
    }

    private int rows(UUID hold) {
        return jdbc.sql("select count(*) from booking where hold_id = :hold")
                .param("hold", hold)
                .query(Integer.class)
                .single();
    }

    private static void expectError(RestTestClient.ResponseSpec response, int status, String code) {
        response.expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
