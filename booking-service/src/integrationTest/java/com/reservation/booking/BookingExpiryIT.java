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
 * Süre aşımı, uçtan uca (ADR-0044, #65): tarama işi Quartz'ta tekrarlayan tek tetikle çalışır; rezervasyon açılınca
 * tetik yazılmaz. Bu testte bekleme payı yok ({@code booking.expiry.grace=0s}), tarama yarım saniyede bir, tutma 2
 * saniyede biter.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.DEFINED_PORT,
        properties = {"booking.expiry.grace=0s", "booking.expiry.interval=500ms"})
@AutoConfigureRestTestClient
@Import({FakeInventory.class, SagaCommands.class})
class BookingExpiryIT {

    private static final int PORT = freePort();
    private static final Duration WAIT = Duration.ofSeconds(20);

    record Booking(String id, String status) {}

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
    SagaCommands.Sender saga;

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

    /** Rezervasyona bağlı tetik sayısı: önceki sürümün düzeni (rezervasyon başına bir tetik). */
    private long triggersOf(UUID booking) {
        return jdbc.sql("""
                        select count(*) from qrtz_triggers
                         where sched_name = 'booking' and trigger_group = 'booking-expiry' and trigger_name = :id""").param("id", booking.toString()).query(Long.class).single();
    }

    /** Taramanın tek tetiği: tekrarlayan, işine bağlı, yarım saniyede bir. */
    @Test
    void theScanIsOneRecurringTrigger() {
        long interval = jdbc.sql("""
                        select s.repeat_interval from qrtz_triggers t
                          join qrtz_simple_triggers s using (sched_name, trigger_name, trigger_group)
                         where t.sched_name = 'booking' and t.trigger_group = 'recurring'
                           and t.trigger_name = 'booking-expiry-scan' and t.job_name = 'booking-expiry-scan'""").query(Long.class).single();

        assertThat(interval).isEqualTo(500);
    }

    /** Rezervasyon açılınca tetik yazılmaz: Quartz'ın küme kilidi rezervasyonun yolunda değil (#65). */
    @Test
    void placingABookingWritesNoTrigger() {
        UUID booking = placed(hold(Duration.ofMinutes(10)));

        assertThat(triggersOf(booking)).isZero();
    }

    /** Ödeme gelmedi: tarama rezervasyonu kendiliğinden kapatır, EXPIRED. */
    @Test
    void anUnpaidBookingExpiresOnItsOwn() throws InterruptedException {
        UUID booking = placed(hold(Duration.ofSeconds(2)));

        assertThat(awaitClosed(booking)).isEqualTo("EXPIRED -");
    }

    /** Saga'nın CONFIRM'ü rezervasyonu kapattı; tutmanın bitişi geçse de tarama ona dokunmaz. */
    @Test
    void aPaidBookingStaysConfirmed() throws InterruptedException {
        UUID booking = placed(hold(Duration.ofSeconds(1)));
        pay(booking);
        UUID payment = UUID.randomUUID();

        saga.confirm(booking.toString(), payment);
        assertThat(awaitClosed(booking)).isEqualTo("CONFIRMED " + payment);
        Thread.sleep(1_500);

        assertThat(stored(booking)).isEqualTo("CONFIRMED " + payment);
    }

    /**
     * Sonucu saga yazar (ADR-0076): tutma bitti ama ödemenin sonucu gelmedi, tarama PAYING'e dokunmaz. Saga parayı
     * alamadığını söyleyince (REOPEN) rezervasyon yeniden ödeme bekler; tutması bittiği için sonraki tur onu kapatır.
     */
    @Test
    void aPayingBookingWaitsForTheSagaAndExpiresWhenReopened() throws InterruptedException {
        UUID booking = placed(hold(Duration.ofSeconds(1)));
        pay(booking);

        Thread.sleep(2_500);

        assertThat(stored(booking)).isEqualTo("PAYING -");

        saga.reopen(booking.toString(), "CARD_DECLINED");
        assertThat(awaitClosed(booking)).isEqualTo("EXPIRED -");
    }

    /**
     * Geçiş (genişlet, #77'de daralt): önceki sürümün kopyaları rezervasyon başına tetik kurar. Quartz tetiği ancak işin
     * tanımı tabloda varsa kurar; tanım kalkmış olsaydı geçiş boyunca eski kopyalar rezervasyon açamazdı. Kalan tetiğin
     * işi rezervasyonu aynı kuralla kapatır ({@code BookingExpiryJobTest}, {@code BookingServiceTest}).
     */
    @Test
    void theJobOfThePreviousVersionsTriggersStays() {
        String job = jdbc.sql("""
                        select job_class_name from qrtz_job_details
                         where sched_name = 'booking' and job_group = 'booking' and job_name = 'booking-expiry'""").query(String.class).single();

        assertThat(job).isEqualTo("com.reservation.booking.adapter.in.scheduling.BookingExpiryJob");
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
