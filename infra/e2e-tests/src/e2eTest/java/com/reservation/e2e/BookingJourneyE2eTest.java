package com.reservation.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.reservation.e2e.Allocation.Kind;
import com.reservation.e2e.Allocation.State;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Rezervasyonun yolculuğu, üç ayırma türünde (ADR-0093; iptal ADR-0094): gateway üzerinden, gerçek imajlarla açılmış sistemde. Ödeme
 * saga-service'in orkestrasyonuyla (ADR-0076): istek 202 ve {@code PAYING}, sonuç rezervasyon sorgulanarak beklenir.
 *
 * <ul>
 *   <li>Mutlu yol: tut, rezervasyon aç, reddedilen kart, sonra öde; onaylı, satış inventory'de, aynı birim yeniden
 *       tutulamaz, e-postalar müşteride.
 *   <li>Müşteri vazgeçer: tutma bırakılır, birim boşalır, o tutmayla rezervasyon açılamaz.
 *   <li>Tutma ödemeden önce düşer: para alınır, satış reddedilir, para iade edilir (telafi); rezervasyon
 *       {@code FAILED}, birim boş.
 *   <li>Sağlayıcı ödemeden önce etkinliği iptal eder ya da kaynağı kapatır: ödeme iade edilir, yeni tutma 409.
 *   <li>Sağlayıcı onaylı rezervasyonun etkinliğini iptal eder ya da kaynağını kapatır (ADR-0094): rezervasyon
 *       {@code CANCELLED}, nedeni sağlayıcının, para iade edilir, e-posta "iptal edildi".
 *   <li>Müşteri onaylı rezervasyonu iptal eder (ADR-0094): 202 ve {@code CANCELLING}, aynı anahtarla tekrar aynı
 *       yanıt, sonunda {@code CANCELLED}; birim boşalır ve yeniden tutulur, ikinci iptal 409.
 * </ul>
 *
 * Süre aşımı (ödemesiz rezervasyonun kapanması) burada yok: tutma on dakika yaşar; {@code BookingExpiryIT} aynı yolu
 * kısa süreyle sınar (ADR-0092).
 */
class BookingJourneyE2eTest {

    /** Ödemenin sonucu en çok bu kadar beklenir (smoke ile aynı). */
    private static final Duration SETTLE = Duration.ofSeconds(30);

    private static final String CUSTOMER_EMAIL = "ayse@reservation.test";

    private final Gateway gateway = new Gateway(E2eSettings.fromSystemProperties());
    private String provider = "";
    private String customer = "";

    @BeforeEach
    void tokens() {
        provider = gateway.token("orhan");
        customer = gateway.token("ayse");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aBookingPaidAfterADeclineIsConfirmedAndSold(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String holdId = allocation.hold(customer).expect(201).text("id");

        var booking = gateway.post("/api/v1/bookings", customer, allocation.bookingRequest(holdId))
                .expect(201);
        String bookingId = booking.text("id");
        assertThat(booking.text("status")).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.text("kind")).isEqualTo(kind.name());
        assertThat(booking.body().path("price").path("amount").decimalValue()).isEqualByComparingTo(allocation.price());

        pay(bookingId, "card-declined");
        var declined = settled(bookingId);
        assertThat(declined.text("status")).isEqualTo("PENDING_PAYMENT");
        assertThat(declined.text("paymentFailure")).isEqualTo("CARD_DECLINED");

        pay(bookingId, "card");
        var confirmed = settled(bookingId);
        assertThat(confirmed.text("status")).isEqualTo("CONFIRMED");
        assertThat(confirmed.text("paymentId")).isNotBlank();
        assertThat(confirmed.body().path("paymentFailure").isNull()).isTrue();

        assertThat(allocation.state(customer)).isEqualTo(State.SOLD);
        if (kind != Kind.QUANTITY) {
            // Adet türünde bölümde yer kalıyor: yeni tutma geçer.
            assertThat(allocation.hold(customer).expect(409).text("errorCode")).startsWith("INV-BUS-");
        }
        expectEmails(bookingId, "Rezervasyonunuz alındı", "Rezervasyonunuz onaylandı");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aReleasedHoldIsFreeAndCannotBeBooked(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String holdId = allocation.hold(customer).expect(201).text("id");
        assertThat(allocation.state(customer)).isNotEqualTo(State.FREE);

        allocation.release(customer, holdId).expect(204);

        assertThat(allocation.state(customer)).isEqualTo(State.FREE);
        var refused = gateway.post("/api/v1/bookings", customer, allocation.bookingRequest(holdId))
                .expect(404);
        assertThat(refused.text("errorCode")).isEqualTo("BKG-BUS-0001");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aHoldLostBeforePaymentIsRefunded(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String holdId = allocation.hold(customer).expect(201).text("id");
        String bookingId = gateway.post("/api/v1/bookings", customer, allocation.bookingRequest(holdId))
                .expect(201)
                .text("id");

        allocation.release(customer, holdId).expect(204);
        pay(bookingId, "card");

        var failed = settled(bookingId);
        assertThat(failed.text("status")).isEqualTo("FAILED");
        assertThat(failed.text("paymentId"))
                .as("para alındı, sonra iade edildi")
                .isNotBlank();
        assertThat(allocation.state(customer)).isEqualTo(State.FREE);
        expectEmails(bookingId, "Rezervasyonunuz alındı", "Rezervasyonunuz tamamlanamadı");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aProviderCancellationBeforePaymentRefundsThePayment(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String holdId = allocation.hold(customer).expect(201).text("id");
        String bookingId = gateway.post("/api/v1/bookings", customer, allocation.bookingRequest(holdId))
                .expect(201)
                .text("id");

        allocation.cancel(provider);
        pay(bookingId, "card");

        var failed = settled(bookingId);
        assertThat(failed.text("status")).isEqualTo("FAILED");
        assertThat(allocation.hold(customer).expect(409).text("errorCode")).isEqualTo(allocation.closedCode());
        expectEmails(bookingId, "Rezervasyonunuz alındı", "Rezervasyonunuz tamamlanamadı");
    }

    /** Sağlayıcının iptali onaylı rezervasyonu iptal saga'sına sokar (ADR-0094): geri alma, iade, {@code CANCELLED}. */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void aProviderCancellationCancelsAConfirmedBookingAndRefunds(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String bookingId = confirmed(allocation);

        allocation.cancel(provider);

        var cancelled = settledCancellation(bookingId);
        assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
        assertThat(cancelled.text("cancellationReason")).isEqualTo(allocation.cancellationReason());
        assertThat(cancelled.text("paymentId"))
                .as("para alındı, sonra iade edildi")
                .isNotBlank();
        assertThat(allocation.hold(customer).expect(409).text("errorCode")).isEqualTo(allocation.closedCode());
        expectEmails(bookingId, "Rezervasyonunuz alındı", "Rezervasyonunuz onaylandı", "Rezervasyonunuz iptal edildi");
    }

    /** Müşterinin iptali (ADR-0094): 202 ve {@code CANCELLING}; aynı anahtar aynı yanıt; birim boşalır, ikinci iptal 409. */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void aCustomerCancelsAConfirmedBookingOnceAndTheUnitIsFreeAgain(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String bookingId = confirmed(allocation);
        String path = "/api/v1/bookings/" + bookingId + "/cancel";
        Map<String, String> key = Map.of("Idempotency-Key", UUID.randomUUID().toString());

        var accepted = gateway.post(path, customer, null, key).expect(202);
        assertThat(accepted.text("status")).isEqualTo("CANCELLING");
        assertThat(accepted.text("cancellationReason")).isEqualTo("CUSTOMER");
        assertThat(accepted.header("Location"))
                .hasValue(gateway.settings()
                        .baseUrl()
                        .resolve("/api/v1/bookings/" + bookingId)
                        .toString());
        assertThat(accepted.header("ETag")).isPresent();
        var replayed = gateway.post(path, customer, null, key).expect(202);
        assertThat(replayed.header("Idempotent-Replayed")).hasValue("true");
        assertThat(replayed.text("status")).isEqualTo("CANCELLING");

        var cancelled = settledCancellation(bookingId);
        assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
        assertThat(cancelled.text("cancellationReason")).isEqualTo("CUSTOMER");
        assertThat(allocation.state(customer)).isEqualTo(State.FREE);
        allocation.hold(customer).expect(201);
        var refused = gateway.post(
                        path,
                        customer,
                        null,
                        Map.of("Idempotency-Key", UUID.randomUUID().toString()))
                .expect(409);
        assertThat(refused.text("errorCode")).isEqualTo("BKG-BUS-0008");
        expectEmails(bookingId, "Rezervasyonunuz alındı", "Rezervasyonunuz onaylandı", "Rezervasyonunuz iptal edildi");
    }

    /** Tut, rezervasyon aç, öde: {@code CONFIRMED} rezervasyonun kimliği. */
    private String confirmed(Allocation allocation) {
        String holdId = allocation.hold(customer).expect(201).text("id");
        String bookingId = gateway.post("/api/v1/bookings", customer, allocation.bookingRequest(holdId))
                .expect(201)
                .text("id");
        pay(bookingId, "card");
        assertThat(settled(bookingId).text("status")).isEqualTo("CONFIRMED");
        return bookingId;
    }

    /** İptalin sonucu gelene dek ({@code CONFIRMED} ya da {@code CANCELLING} değil) rezervasyonu sorgular. */
    private Response settledCancellation(String bookingId) {
        return await().atMost(SETTLE)
                .pollInterval(Duration.ofMillis(250))
                .until(
                        () -> gateway.get("/api/v1/bookings/" + bookingId, customer)
                                .expect(200),
                        response -> !List.of("CONFIRMED", "CANCELLING")
                                .contains(response.body().path("status").asString()));
    }

    /** Ödeme isteği: 202, {@code PAYING} ve rezervasyonun gateway'deki adresi (ADR-0074, ADR-0077). */
    private void pay(String bookingId, String method) {
        var accepted = gateway.post(
                        "/api/v1/bookings/" + bookingId + "/payment",
                        customer,
                        "{\"paymentMethod\":\"" + method + "\"}",
                        Map.of("Idempotency-Key", UUID.randomUUID().toString()))
                .expect(202);
        assertThat(accepted.text("status")).isEqualTo("PAYING");
        assertThat(accepted.header("Location"))
                .hasValue(gateway.settings()
                        .baseUrl()
                        .resolve("/api/v1/bookings/" + bookingId)
                        .toString());
    }

    /** Ödemenin sonucu gelene dek ({@code PAYING} değil) rezervasyonu sorgular. */
    private Response settled(String bookingId) {
        return await().atMost(SETTLE)
                .pollInterval(Duration.ofMillis(250))
                .until(
                        () -> gateway.get("/api/v1/bookings/" + bookingId, customer)
                                .expect(200),
                        response ->
                                !"PAYING".equals(response.body().path("status").asString()));
    }

    /** Bildirimler (ADR-0072) ayrı bir yoldan: en çok 30 saniye. Mailpit yoksa atlanır. */
    private void expectEmails(String bookingId, String... subjects) {
        var api = gateway.settings().mailpitUrl();
        if (api == null) {
            return;
        }
        var mailpit = new Mailpit(gateway, api);
        await().atMost(SETTLE)
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() ->
                        assertThat(mailpit.subjects(bookingId, CUSTOMER_EMAIL)).containsExactlyInAnyOrder(subjects));
    }
}
