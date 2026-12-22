package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
 * Süre aşımı, uçtan uca (ADR-0044): rezervasyon açılınca {@code qrtz_triggers}'a bir tetik yazılır; Quartz onu tutmanın
 * bitişinde çalıştırır. Bu testte bekleme payı yok ({@code booking.expiry.grace=0s}), tutma 2 saniyede biter.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.DEFINED_PORT,
        properties = {"booking.expiry.grace=0s", "booking.expiry.retry=500ms"})
@AutoConfigureRestTestClient
@Import({FakeInventory.class, FakePayment.class, SagaEvents.class})
class BookingExpiryIT {

    private static final int PORT = freePort();
    private static final Duration WAIT = Duration.ofSeconds(20);

    record Booking(String id, String status) {}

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
    SagaEvents.Publisher saga;

    @Autowired
    JdbcClient jdbc;

    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID ayseId = ReservationKeycloak.subject(ayse);

    /** Tutması {@code expiresIn} sonra biten, ödeme bekleyen rezervasyon. */
    private UUID placed(UUID hold) {
        Booking booking = client.post()
                .uri("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("kind", "SLOT", "holdId", hold, "eventId", UUID.randomUUID()))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Booking.class)
                .getResponseBody();
        return UUID.fromString(Objects.requireNonNull(booking).id());
    }

    private UUID hold(Duration expiresIn) {
        return inventory.held(ayseId, "750.00", Instant.now().plus(expiresIn));
    }

    private String stored(UUID booking) {
        return jdbc.sql("""
                        select status || ' ' || coalesce(cast(payment_id as text), '-') from booking
                         where id = :id""")
                .param("id", booking)
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .single();
    }

    private String awaitClosed(UUID booking) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline) && isOpen(stored(booking))) {
            Thread.sleep(100);
        }
        return stored(booking);
    }

    private static boolean isOpen(String stored) {
        return stored.startsWith("PENDING_PAYMENT") || stored.startsWith("PAYING");
    }

    private void pay(UUID booking) {
        client.post()
                .uri("/api/v1/bookings/{id}/payment", booking)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("paymentMethod", "card"))
                .headers(headers -> {
                    headers.setBearerAuth(ayse);
                    headers.set("Idempotency-Key", UUID.randomUUID().toString());
                })
                .exchange()
                .expectStatus()
                .isAccepted();
    }

    /** Rezervasyonun tetiği: süre aşımı işine bağlı, tutmanın bitişinde (milisaniye, Quartz'ın saklayışı). */
    private Optional<Long> trigger(UUID booking) {
        return jdbc.sql("""
                        select next_fire_time from qrtz_triggers
                         where sched_name = 'booking' and trigger_group = 'booking-expiry' and trigger_name = :id
                           and job_group = 'booking' and job_name = 'booking-expiry'""")
                .param("id", booking.toString())
                .query((rs, row) -> rs.getLong(1))
                .optional();
    }

    /** Tetik kalıcıdır: rezervasyon açılınca tabloda, süre aşımı işine bağlı, tutmanın bitişine kurulu. */
    @Test
    void placingABookingWritesItsTrigger() {
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(10));
        UUID booking = placed(inventory.held(ayseId, "750.00", expiresAt));

        assertThat(trigger(booking)).contains(expiresAt.toEpochMilli());
    }

    /** Ödeme gelmedi: iş kendiliğinden çalışır, rezervasyon EXPIRED; tetik kalkar. */
    @Test
    void anUnpaidBookingExpiresOnItsOwn() throws InterruptedException {
        UUID booking = placed(hold(Duration.ofSeconds(2)));

        assertThat(awaitClosed(booking)).isEqualTo("EXPIRED -");
        assertThat(trigger(booking)).isEmpty();
    }

    /** Satış olayı rezervasyonu kapatınca tetik kalkar. */
    @Test
    void aPaidBookingsTriggerIsRemoved() throws InterruptedException {
        UUID hold = hold(Duration.ofMinutes(10));
        UUID booking = placed(hold);
        pay(booking);
        UUID payment = UUID.randomUUID();

        saga.sold(booking.toString(), payment, hold);

        assertThat(awaitClosed(booking)).isEqualTo("CONFIRMED " + payment);
        assertThat(trigger(booking)).isEmpty();
    }

    /**
     * Emniyet ağı (ADR-0074): ödeme istendi ama sonucu hiç gelmedi, payment'ta da ödeme yok (istek olayı kayboldu). Süre
     * aşımı işi PAYING'i de kapatır: EXPIRED.
     */
    @Test
    void aPayingBookingWithoutAnOutcomeExpires() throws InterruptedException {
        UUID booking = placed(hold(Duration.ofSeconds(2)));
        pay(booking);

        assertThat(awaitClosed(booking)).isEqualTo("EXPIRED -");
        assertThat(trigger(booking)).isEmpty();
    }

    /** Emniyet ağı: para alındı ama satış olayı gelmedi; iş satışı HTTP ile tamamlar. */
    @Test
    void aPayingBookingWhoseOutcomeWasLostIsCompleted() throws InterruptedException {
        UUID hold = hold(Duration.ofSeconds(2));
        UUID booking = placed(hold);
        pay(booking);
        FakePayment.Payment lost = payments.capturedWithoutReply(booking);

        assertThat(awaitClosed(booking)).isEqualTo("CONFIRMED " + lost.id());
        assertThat(inventory.sales(hold)).isEqualTo(1);
    }

    /**
     * Para alındı ama booking'e yanıt dönmedi (istek satıştan önce yarıda kaldı): süre aşımı işi ödemeyi payment'ta
     * bulur, satışı tamamlar. Rezervasyon EXPIRED değil CONFIRMED; para tutulmaz.
     */
    @Test
    void aCapturedButUnrecordedPaymentIsCompleted() throws InterruptedException {
        UUID hold = hold(Duration.ofSeconds(2));
        UUID booking = placed(hold);
        FakePayment.Payment lost = payments.capturedWithoutReply(booking);

        assertThat(awaitClosed(booking)).isEqualTo("CONFIRMED " + lost.id());
        assertThat(inventory.sales(hold)).isEqualTo(1);
        assertThat(payments.refunds(booking)).isEmpty();
    }

    /** Aynısı, ama tutma satılamıyor (yer kalmadı): para iade edilir, rezervasyon FAILED. */
    @Test
    void aCapturedPaymentThatCannotBeSoldIsRefunded() throws InterruptedException {
        UUID hold = hold(Duration.ofSeconds(2));
        inventory.rejectSale(hold, 409, "INV-BUS-0011");
        UUID booking = placed(hold);
        FakePayment.Payment lost = payments.capturedWithoutReply(booking);

        assertThat(awaitClosed(booking)).isEqualTo("FAILED " + lost.id());
        assertThat(payments.refunds(booking)).containsExactly(lost.id());
    }

    /**
     * Süre aşımı sırasında inventory yanıt vermiyor (satış okuma süresini aşıyor): iş vazgeçmez, kendini yeniden
     * planlar (ADR-0053). Ulaşılamama kaynağında {@code ApiCallException}'a çevrilir; iş onu yakalar. Çevrilmeseydi
     * Spring'in {@code ResourceAccessException}'ı işi düşürür, tek seferlik tetik silinir, rezervasyon açık kalırdı.
     */
    @Test
    void anUnreachableInventoryDuringExpiryIsRetried() throws InterruptedException {
        UUID hold = hold(Duration.ofSeconds(1));
        inventory.slowSale(hold, true);
        UUID booking = placed(hold);
        FakePayment.Payment lost = payments.capturedWithoutReply(booking);

        Thread.sleep(FakeInventory.SLOW_MILLIS + 1_000);

        assertThat(stored(booking)).startsWith("PENDING_PAYMENT");
        assertThat(trigger(booking)).as("iş kendini yeniden planladı").isPresent();

        inventory.slowSale(hold, false);
        assertThat(awaitClosed(booking)).isEqualTo("CONFIRMED " + lost.id());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
