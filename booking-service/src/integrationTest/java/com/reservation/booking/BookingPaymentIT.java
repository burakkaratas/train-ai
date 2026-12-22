package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.payment.PaymentEventType;
import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * Rezervasyonun ödemesi, uçtan uca (ADR-0047, ADR-0074): gerçek sunucu, Keycloak, PostgreSQL, Kafka. İstek 202 ve
 * {@code PAYING} döner; sonucu payment'ın ve inventory'nin olayları getirir, test onları yayınlar ({@link SagaEvents}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@AutoConfigureRestTestClient
@Import({FakeInventory.class, FakePayment.class, SagaEvents.class})
class BookingPaymentIT {

    private static final int PORT = freePort();
    private static final Duration WAIT = Duration.ofSeconds(30);

    record Booking(
            String id,
            String status,
            @Nullable String paymentId,
            @Nullable String paymentFailure) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add("spring.http.serviceclient.inventory.base-url", () -> "http://localhost:" + PORT);
        registry.add("spring.http.serviceclient.payment.base-url", () -> "http://localhost:" + PORT);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    FakeInventory.Holds inventory;

    @Autowired
    SagaEvents.Publisher saga;

    @Autowired
    JdbcClient jdbc;

    final String ayse = ReservationKeycloak.accessToken("ayse");
    final String john = ReservationKeycloak.accessToken("john");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final UUID event = UUID.randomUUID();

    /** Uygulama testler arasında paylaşılır, anahtar tablosu da: her testin anahtarları kendine ait. */
    final String run = UUID.randomUUID() + "-";

    /** Ayşe'nin ödeme bekleyen rezervasyonu: tutması ve kimliği. */
    record Placed(UUID hold, String id) {}

    private Placed placed() {
        UUID hold = inventory.held(ayseId, "750.00", Instant.now().plusSeconds(600));
        Booking booking = client.post()
                .uri("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("kind", "SLOT", "holdId", hold, "eventId", event))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Booking.class)
                .getResponseBody();
        return new Placed(hold, Objects.requireNonNull(booking).id());
    }

    private RestTestClient.ResponseSpec pay(String token, String id, @Nullable String key, String method) {
        return client.post()
                .uri("/api/v1/bookings/{id}/payment", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("paymentMethod", method))
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (key != null) {
                        headers.set("Idempotency-Key", run + key);
                    }
                })
                .exchange();
    }

    private Booking paying(String id, String key) {
        Booking booking = pay(ayse, id, key, "card")
                .expectStatus()
                .isAccepted()
                .returnResult(Booking.class)
                .getResponseBody();
        assertThat(booking).isNotNull();
        return booking;
    }

    /** Müşterinin sorgusu: 202'nin {@code Location}'ı. */
    private Booking polled(String id) {
        Booking booking = client.get()
                .uri("/api/v1/bookings/{id}", id)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Booking.class)
                .getResponseBody();
        return Objects.requireNonNull(booking);
    }

    private String stored(String id) {
        return jdbc.sql("select status || ' ' || coalesce(cast(payment_id as text), '-') from booking"
                        + " where id = cast(:id as uuid)")
                .param("id", id)
                .query(String.class)
                .single();
    }

    /** Olay işlenene kadar: rezervasyonun sonucu beklenen durumdan ayrılınca. */
    private Booking settled(String id) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline) && stored(id).startsWith("PAYING")) {
            Thread.sleep(100);
        }
        return polled(id);
    }

    /** İstek beklemeden döner: 202, rezervasyonun adresi, PAYING. Para henüz alınmadı, satış yok. */
    @Test
    void aPaymentRequestIsAccepted() {
        Placed placed = placed();

        Booking booking = pay(ayse, placed.id(), "k1", "card")
                .expectStatus()
                .isAccepted()
                .expectHeader()
                .valueEquals("Location", "http://localhost:" + PORT + "/api/v1/bookings/" + placed.id())
                .expectHeader()
                .doesNotExist("Idempotent-Replayed")
                .returnResult(Booking.class)
                .getResponseBody();

        assertThat(booking).isNotNull();
        assertThat(booking.status()).isEqualTo("PAYING");
        assertThat(booking.paymentId()).isNull();
        assertThat(stored(placed.id())).isEqualTo("PAYING -");
        assertThat(polled(placed.id()).status()).isEqualTo("PAYING");
        assertThat(inventory.sales(placed.hold())).isZero();
    }

    /** Para alındı, inventory sattı: satış olayı rezervasyonu ödemesiyle CONFIRMED yapar. */
    @Test
    void aSoldHoldConfirmsTheBooking() throws InterruptedException {
        Placed placed = placed();
        paying(placed.id(), "k1");
        UUID payment = UUID.randomUUID();

        // Paranın alındığı olay booking'in değil (satışı inventory yapar): atlanır.
        saga.payment(PaymentEventType.CAPTURED, placed.id(), payment, null);
        saga.sold(placed.id(), payment, placed.hold());

        Booking confirmed = settled(placed.id());
        assertThat(confirmed.status()).isEqualTo("CONFIRMED");
        assertThat(confirmed.paymentId()).isEqualTo(payment.toString());
        expectError(pay(ayse, placed.id(), "k2", "card"), 409, "BKG-BUS-0004");
    }

    /** Ret: rezervasyon yeniden ödeme bekler, müşteri nedeni görür; başka bir anahtarla yeniden öder. */
    @Test
    void aDeclinedPaymentCanBeRetried() throws InterruptedException {
        Placed placed = placed();
        paying(placed.id(), "k1");

        saga.payment(PaymentEventType.DECLINED, placed.id(), UUID.randomUUID(), "CARD_DECLINED");

        Booking declined = settled(placed.id());
        assertThat(declined.status()).isEqualTo("PENDING_PAYMENT");
        assertThat(declined.paymentFailure()).isEqualTo("CARD_DECLINED");
        assertThat(declined.paymentId()).isNull();

        Booking again = paying(placed.id(), "k2");
        assertThat(again.status()).isEqualTo("PAYING");
        assertThat(again.paymentFailure()).isNull();
    }

    /** Sağlayıcıya ulaşılamadı: para alınmadı, aynı biçimde yeniden ödenir. */
    @Test
    void anUnreachableProviderReopensTheBooking() throws InterruptedException {
        Placed placed = placed();
        paying(placed.id(), "k1");

        saga.payment(PaymentEventType.FAILED, placed.id(), UUID.randomUUID(), null);

        Booking failed = settled(placed.id());
        assertThat(failed.status()).isEqualTo("PENDING_PAYMENT");
        assertThat(failed.paymentFailure()).isEqualTo("provider-unreachable");
    }

    /** inventory satamadı, payment iade etti: FAILED, ödemesiyle; yeniden ödenmez. */
    @Test
    void aRefundedPaymentFailsTheBooking() throws InterruptedException {
        Placed placed = placed();
        paying(placed.id(), "k1");
        UUID payment = UUID.randomUUID();

        saga.payment(PaymentEventType.REFUNDED, placed.id(), payment, null);

        Booking failed = settled(placed.id());
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.paymentId()).isEqualTo(payment.toString());
        expectError(pay(ayse, placed.id(), "k2", "card"), 409, "BKG-BUS-0004");
    }

    /** Aynı anahtar: ikinci istek yayınlanmaz, aynı yanıt döner. */
    @Test
    void aRepeatedPaymentIsReplayed() {
        Placed placed = placed();
        Booking first = paying(placed.id(), "k1");

        pay(ayse, placed.id(), "k1", "card")
                .expectStatus()
                .isAccepted()
                .expectHeader()
                .valueEquals("Idempotent-Replayed", "true")
                .expectBody(Booking.class)
                .isEqualTo(first);
    }

    /**
     * Tekrar rezervasyonun şimdiki halini döner, kaydedilmiş yanıtı değil: sonuç bu arada geldiyse CONFIRMED. İstemci
     * tekrarla da sorgulamış olur; ödeme yeniden istenmez.
     */
    @Test
    void aRepeatAfterTheOutcomeShowsIt() throws InterruptedException {
        Placed placed = placed();
        paying(placed.id(), "k1");
        UUID payment = UUID.randomUUID();
        saga.sold(placed.id(), payment, placed.hold());
        settled(placed.id());

        Booking replayed = pay(ayse, placed.id(), "k1", "card")
                .expectStatus()
                .isAccepted()
                .expectHeader()
                .valueEquals("Idempotent-Replayed", "true")
                .returnResult(Booking.class)
                .getResponseBody();

        assertThat(replayed).isNotNull();
        assertThat(replayed.status()).isEqualTo("CONFIRMED");
        assertThat(replayed.paymentId()).isEqualTo(payment.toString());
    }

    /** Sonucu beklenen rezervasyon başka bir anahtarla ödenmez. */
    @Test
    void aPayingBookingIsNotPaidWithAnotherKey() {
        Placed placed = placed();
        paying(placed.id(), "k1");

        expectError(pay(ayse, placed.id(), "k2", "card"), 409, "BKG-BUS-0004");
    }

    @Test
    void theSameKeyForAnotherRequestIsRejected() {
        Placed placed = placed();
        paying(placed.id(), "k1");

        expectError(pay(ayse, placed.id(), "k1", "card-other"), 422, "PLT-BUS-0004");
        expectError(pay(ayse, placed().id(), "k1", "card"), 422, "PLT-BUS-0004");
    }

    /** Ayrı anahtarlarla aynı anda: biri PAYING yazar, öbürleri 409 (koşullu güncelleme). */
    @Test
    void concurrentPaymentsRequestOnce() throws Exception {
        Placed placed = placed();
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> requests = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                String key = "k" + i;
                requests.add(pool.submit(() -> {
                    start.await();
                    return pay(ayse, placed.id(), key, "card")
                            .returnResult(String.class)
                            .getStatus()
                            .value();
                }));
            }
            start.countDown();
            for (Future<Integer> request : requests) {
                statuses.add(request.get());
            }
        }

        assertThat(statuses).containsOnlyOnce(202).allMatch(status -> status == 202 || status == 409);
        assertThat(stored(placed.id())).isEqualTo("PAYING -");
    }

    @Test
    void onlyTheCustomerPaysTheirBooking() {
        Placed placed = placed();

        expectError(pay(john, placed.id(), "k1", "card"), 404, "BKG-BUS-0003");
        expectError(pay(ayse, placed.id(), null, "card"), 400, "PLT-VAL-0011");
        assertThat(stored(placed.id())).isEqualTo("PENDING_PAYMENT -");
    }

    /** Tutması düşmüş rezervasyon ödenmez: istek yayınlanmaz. */
    @Test
    void anExpiredBookingIsNotPaid() {
        Placed placed = placed();
        jdbc.sql("update booking set expires_at = now() - interval '1 second' where id = cast(:id as uuid)")
                .param("id", placed.id())
                .update();

        expectError(pay(ayse, placed.id(), "k1", "card"), 409, "BKG-BUS-0004");
        assertThat(stored(placed.id())).isEqualTo("PENDING_PAYMENT -");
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
