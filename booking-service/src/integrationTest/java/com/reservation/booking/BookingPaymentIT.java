package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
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
 * Rezervasyonun ödemesi, uçtan uca (ADR-0047): gerçek sunucu, Keycloak, PostgreSQL; inventory ve payment sahte
 * ({@link FakeInventory}, {@link FakePayment}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@AutoConfigureRestTestClient
@Import({FakeInventory.class, FakePayment.class})
class BookingPaymentIT {

    private static final int PORT = freePort();

    record Booking(String id, String status, @Nullable String paymentId) {}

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
    FakePayment.Ledger payments;

    @Autowired
    JdbcClient jdbc;

    final String ayse = ReservationKeycloak.accessToken("ayse");
    final String john = ReservationKeycloak.accessToken("john");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final UUID event = UUID.randomUUID();

    /** Uygulama testler arasında paylaşılır, anahtar tablosu da: her testin anahtarları kendine ait. */
    final String run = UUID.randomUUID() + "-";

    /** Ayşe'nin ödeme bekleyen rezervasyonu: tutması ve kimliği. */
    record Placed(UUID hold, String id) {

        UUID booking() {
            return UUID.fromString(id);
        }
    }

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

    private Booking paid(String id, String key, String method) {
        Booking booking = pay(ayse, id, key, method)
                .expectStatus()
                .isOk()
                .returnResult(Booking.class)
                .getResponseBody();
        assertThat(booking).isNotNull();
        return booking;
    }

    private String stored(String id) {
        return jdbc.sql(
                        "select status || ' ' || coalesce(cast(payment_id as text), '-') from booking where id = cast(:id as uuid)")
                .param("id", id)
                .query(String.class)
                .single();
    }

    /** Önce para, sonra satış: rezervasyon CONFIRMED, ödemesiyle. inventory Ayşe adına satar. */
    @Test
    void aPaidBookingIsConfirmed() {
        Placed placed = placed();

        Booking booking = pay(ayse, placed.id(), "k1", "card")
                .expectStatus()
                .isOk()
                .expectHeader()
                .doesNotExist("Idempotent-Replayed")
                .returnResult(Booking.class)
                .getResponseBody();

        assertThat(booking).isNotNull();
        assertThat(booking.status()).isEqualTo("CONFIRMED");
        assertThat(booking.paymentId()).isNotNull();
        assertThat(stored(placed.id())).isEqualTo("CONFIRMED " + booking.paymentId());
        assertThat(inventory.sales(placed.hold())).isEqualTo(1);
        assertThat(inventory.path(placed.hold())).contains("confirm events/" + event);
        assertThat(payments.requests(placed.booking())).singleElement().satisfies(request -> {
            assertThat(request.bookingId()).hasToString(placed.id());
            assertThat(request.customerId()).isEqualTo(ayseId);
            assertThat(request.amount()).isEqualTo(new FakePayment.Amount(new BigDecimal("750.00"), "TRY"));
            assertThat(request.method()).isEqualTo("card");
            assertThat(request.providerId()).isEqualTo(FakeInventory.PROVIDER);
        });
        // Müşterinin anahtarı payment'a olduğu gibi gitmez: rezervasyondan türetilmiş bir UUID.
        assertThat(payments.keys(placed.booking()))
                .singleElement()
                .satisfies(key -> assertThat(UUID.fromString(key)).isNotNull());
    }

    /** Aynı anahtar: para yeniden alınmaz, aynı sonuç döner. */
    @Test
    void aRepeatedPaymentIsReplayed() {
        Placed placed = placed();
        Booking first = paid(placed.id(), "k1", "card");

        pay(ayse, placed.id(), "k1", "card")
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Idempotent-Replayed", "true")
                .expectBody(Booking.class)
                .isEqualTo(first);
        assertThat(payments.keys(placed.booking())).hasSize(1);
        assertThat(inventory.sales(placed.hold())).isEqualTo(1);
    }

    @Test
    void aPaidBookingIsNotPaidWithAnotherKey() {
        Placed placed = placed();
        paid(placed.id(), "k1", "card");

        expectError(pay(ayse, placed.id(), "k2", "card"), 409, "BKG-BUS-0004");
        assertThat(payments.keys(placed.booking())).hasSize(1);
    }

    @Test
    void theSameKeyForAnotherRequestIsRejected() {
        Placed placed = placed();
        paid(placed.id(), "k1", "card");

        expectError(pay(ayse, placed.id(), "k1", "card-other"), 422, "PLT-BUS-0004");
        expectError(pay(ayse, placed().id(), "k1", "card"), 422, "PLT-BUS-0004");
    }

    /** Ret: rezervasyon ödeme bekler, başka bir yöntemle yeni anahtarla ödenir. */
    @Test
    void aDeclinedPaymentCanBeRetriedWithAnotherMethod() {
        Placed placed = placed();

        expectError(pay(ayse, placed.id(), "k1", "card-declined"), 422, "BKG-BUS-0005");
        assertThat(stored(placed.id())).isEqualTo("PENDING_PAYMENT -");
        assertThat(inventory.sales(placed.hold())).isZero();

        assertThat(paid(placed.id(), "k2", "card").status()).isEqualTo("CONFIRMED");
    }

    /** Para alındı ama tutma bu arada düştü: para hemen iade edilir, rezervasyon FAILED. */
    @Test
    void aSaleRejectedAfterTheChargeIsRefunded() {
        Placed placed = placed();
        inventory.rejectSale(placed.hold(), 404, "INV-BUS-0012");

        Booking failed = paid(placed.id(), "k1", "card");

        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(payments.refunds(placed.booking()))
                .containsExactly(UUID.fromString(String.valueOf(failed.paymentId())));
        assertThat(stored(placed.id())).isEqualTo("FAILED " + failed.paymentId());
        expectError(pay(ayse, placed.id(), "k2", "card"), 409, "BKG-BUS-0004");
    }

    @Test
    void aSoldOutSaleIsRefundedToo() {
        Placed placed = placed();
        inventory.rejectSale(placed.hold(), 409, "INV-BUS-0020");

        assertThat(paid(placed.id(), "k1", "card").status()).isEqualTo("FAILED");
        assertThat(payments.refunds(placed.booking())).hasSize(1);
    }

    /** Sağlayıcıya ulaşılamadı: para alınmadı, rezervasyon ödeme bekler; aynı anahtarla yeniden denenir. */
    @Test
    void anUnreachableProviderIsABadGatewayWithNoCharge() {
        Placed placed = placed();

        expectError(pay(ayse, placed.id(), "k1", "card-unavailable"), 502, "BKG-API-0001");
        assertThat(stored(placed.id())).isEqualTo("PENDING_PAYMENT -");
        assertThat(inventory.sales(placed.hold())).isZero();
    }

    /**
     * Para alındı ama yanıt geç kaldı (booking'in okuma zaman aşımı). Platform aynı {@code Idempotency-Key} ile yeniden
     * dener (ADR-0069): payment aynı ödemeyi döner, para ikinci kez alınmaz, müşteri tek istekte onayı görür. step-07'den
     * önce müşteri 502 alır ve kendisi yeniden denerdi.
     */
    @Test
    void aTimedOutPaymentIsRetriedByThePlatformWithoutASecondCharge() {
        Placed placed = placed();

        Booking paid = paid(placed.id(), "k1", "card-slow");

        assertThat(paid.status()).isEqualTo("CONFIRMED");
        assertThat(payments.charges(placed.booking())).isEqualTo(1);
        assertThat(payments.keys(placed.booking()))
                .as("ilk deneme ve platformun yeniden denemesi, aynı anahtarla")
                .hasSize(2)
                .containsOnly(payments.keys(placed.booking()).getFirst());
    }

    /**
     * Satış zaman aşımına uğradı (platformun üç denemesi de, ADR-0069): para alınmış, iade edilmez; müşterinin yeniden
     * denemesi parayı yeniden almaz, satar.
     */
    @Test
    void aTimedOutSaleIsRetriedWithoutASecondCharge() {
        Placed placed = placed();
        inventory.slowSale(placed.hold(), true);

        expectError(pay(ayse, placed.id(), "k1", "card"), 502, "PLT-API-0001");
        assertThat(stored(placed.id())).isEqualTo("PENDING_PAYMENT -");
        assertThat(payments.refunds(placed.booking())).isEmpty();

        inventory.slowSale(placed.hold(), false);
        assertThat(paid(placed.id(), "k1", "card").status()).isEqualTo("CONFIRMED");
        assertThat(payments.charges(placed.booking())).isEqualTo(1);
    }

    /** Ayrı anahtarlarla aynı anda: biri öder, öbürleri 409; para bir kez alınır. */
    @Test
    void concurrentPaymentsChargeOnce() throws Exception {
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

        assertThat(statuses).containsOnlyOnce(200).allMatch(status -> status == 200 || status == 409);
        assertThat(payments.charges(placed.booking())).isEqualTo(1);
        assertThat(stored(placed.id())).startsWith("CONFIRMED ");
    }

    @Test
    void onlyTheCustomerPaysTheirBooking() {
        Placed placed = placed();

        expectError(pay(john, placed.id(), "k1", "card"), 404, "BKG-BUS-0003");
        expectError(pay(ayse, placed.id(), null, "card"), 400, "PLT-VAL-0011");
        assertThat(payments.keys(placed.booking())).isEmpty();
    }

    /** Tutması düşmüş rezervasyon ödenmez: para alınmaz. */
    @Test
    void anExpiredBookingIsNotCharged() {
        Placed placed = placed();
        jdbc.sql("update booking set expires_at = now() - interval '1 second' where id = cast(:id as uuid)")
                .param("id", placed.id())
                .update();

        expectError(pay(ayse, placed.id(), "k1", "card"), 409, "BKG-BUS-0004");
        assertThat(payments.keys(placed.booking())).isEmpty();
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
