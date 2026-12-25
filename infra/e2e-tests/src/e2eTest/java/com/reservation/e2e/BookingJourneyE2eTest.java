package com.reservation.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.reservation.e2e.Allocation.Kind;
import com.reservation.e2e.Allocation.State;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Rezervasyonun yolculuğu, üç ayırma türünde (ADR-0093): gateway üzerinden, gerçek imajlarla açılmış sistemde. Ödeme
 * saga-service'in orkestrasyonuyla (ADR-0076): istek 202 ve {@code PAYING}, sonuç rezervasyon sorgulanarak beklenir.
 *
 * <ul>
 *   <li>Mutlu yol: tut, rezervasyon aç, reddedilen kart, sonra öde; onaylı, satış inventory'de, aynı birim yeniden
 *       tutulamaz, e-postalar müşteride.
 *   <li>Müşteri vazgeçer: tutma bırakılır, birim boşalır, o tutmayla rezervasyon açılamaz.
 *   <li>Tutma ödemeden önce düşer: para alınır, satış reddedilir, para iade edilir (telafi); rezervasyon
 *       {@code FAILED}, birim boş.
 *   <li>Sağlayıcı etkinliği iptal eder (slot ve adet): ödeme iade edilir, iptal edilmiş etkinlikte yeni tutma 409.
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
    void aCancelledEventRefundsThePayment(Kind kind) {
        var allocation = Allocation.prepare(kind, gateway, provider);
        String holdId = allocation.hold(customer).expect(201).text("id");
        String bookingId = gateway.post("/api/v1/bookings", customer, allocation.bookingRequest(holdId))
                .expect(201)
                .text("id");

        assumeTrue(allocation.cancel(provider), "aralık türünde etkinlik yok, kaynağı kapatan uç da yok");
        pay(bookingId, "card");

        var failed = settled(bookingId);
        assertThat(failed.text("status")).isEqualTo("FAILED");
        assertThat(allocation.hold(customer).expect(409).text("errorCode")).isEqualTo("INV-BUS-0009");
        expectEmails(bookingId, "Rezervasyonunuz alındı", "Rezervasyonunuz tamamlanamadı");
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
