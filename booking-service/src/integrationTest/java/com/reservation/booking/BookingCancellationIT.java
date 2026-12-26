package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.CancellationReason;
import com.reservation.events.inventory.CatalogEntry;
import com.reservation.events.inventory.CatalogEntryStatus;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.events.inventory.CatalogEventType;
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
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Rezervasyonun iptali, uçtan uca (ADR-0094): gerçek sunucu, Keycloak, PostgreSQL, Kafka. Müşterinin isteği 202 ve
 * {@code CANCELLING} döner, {@code CANCEL_REQUESTED} olayı çıkar; sonucu saga'nın komutları getirir
 * ({@link SagaCommands}). Sağlayıcının iptali katalog olayından gelir: etkinliğin onaylı rezervasyonları iptale girer.
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@AutoConfigureRestTestClient
@Import({FakeInventory.class, SagaCommands.class, BookingCancellationIT.Catalog.class})
class BookingCancellationIT {

    private static final int PORT = freePort();
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String CATALOG = "inventory.catalog";

    record Booking(
            String id,
            String status,
            @Nullable String paymentId,
            @Nullable String cancellationReason) {}

    /** Katalog topic'ini üreticisi (inventory) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Catalog {

        @Bean
        NewTopic inventoryCatalogForTest() {
            return TopicBuilder.name(CATALOG).partitions(3).build();
        }
    }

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
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    @Autowired
    JdbcClient jdbc;

    final String ayse = ReservationKeycloak.accessToken("ayse");
    final String john = ReservationKeycloak.accessToken("john");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final UUID event = UUID.randomUUID();
    final UUID payment = UUID.randomUUID();

    /** Uygulama testler arasında paylaşılır, anahtar tablosu da: her testin anahtarları kendine ait. */
    final String run = UUID.randomUUID() + "-";

    /** İstek 202 ile kabul edilir: CANCELLING, nedeni müşteri, Location ve ETag; aynı anahtar aynı yanıtı döner. */
    @Test
    void aCancellationIsAcceptedOnceAndPublished() throws InterruptedException {
        String id = confirmed();

        Booking cancelling = cancel(ayse, id, "k1", null)
                .expectStatus()
                .isAccepted()
                .expectHeader()
                .valueEquals("Location", "http://localhost:" + PORT + "/api/v1/bookings/" + id)
                .expectHeader()
                .exists("ETag")
                .expectHeader()
                .doesNotExist("Idempotent-Replayed")
                .returnResult(Booking.class)
                .getResponseBody();
        Booking replayed = cancel(ayse, id, "k1", null)
                .expectStatus()
                .isAccepted()
                .expectHeader()
                .valueEquals("Idempotent-Replayed", "true")
                .returnResult(Booking.class)
                .getResponseBody();

        assertThat(cancelling).isNotNull();
        assertThat(cancelling.status()).isEqualTo("CANCELLING");
        assertThat(cancelling.cancellationReason()).isEqualTo("CUSTOMER");
        assertThat(cancelling.paymentId()).isEqualTo(payment.toString());
        assertThat(Objects.requireNonNull(replayed).status()).isEqualTo("CANCELLING");
        assertThat(stored(id)).isEqualTo("CANCELLING CUSTOMER");
        expectError(cancel(ayse, id, "k2", null), 409, "BKG-BUS-0008");
        BookingEvent requested = eventsOf(id, BookingEventType.CANCEL_REQUESTED).getFirst();
        assertThat(requested.getPaymentId()).isEqualTo(payment.toString());
        assertThat(requested.getCancellation()).isEqualTo(CancellationReason.CUSTOMER);
        assertThat(requested.getVersion()).isEqualTo(4L);
        assertThat(eventsOf(id, BookingEventType.CANCEL_REQUESTED)).hasSize(1);
    }

    /** Yalnızca onaylı rezervasyon, yalnızca sahibi, yalnızca güncel sürümle (If-Match, ADR-0028). */
    @Test
    void onlyTheOwnerCancelsAConfirmedBookingAtItsCurrentVersion() throws InterruptedException {
        String pending = placed();
        String id = confirmed();

        expectError(cancel(ayse, pending, "k1", null), 409, "BKG-BUS-0008");
        expectError(cancel(john, id, "k2", null), 404, "BKG-BUS-0003");
        expectError(cancel(ayse, id, "k3", "\"1\""), 412, "PLT-BUS-0002");
        assertThat(stored(id)).isEqualTo("CONFIRMED -");
        String etag = client.get()
                .uri("/api/v1/bookings/{id}", id)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Booking.class)
                .getResponseHeaders()
                .getETag();
        cancel(ayse, id, "k4", etag).expectStatus().isAccepted();
        assertThat(stored(id)).isEqualTo("CANCELLING CUSTOMER");
    }

    /** Saga'nın sonucu: CANCEL rezervasyonu ödemesiyle CANCELLED yapar; KEEP onaya döndürür, nedeni siler. */
    @Test
    void theSagaOutcomeEndsTheCancellation() throws InterruptedException {
        String cancelled = confirmed();
        String kept = confirmed();
        cancel(ayse, cancelled, "k1", null).expectStatus().isAccepted();
        cancel(ayse, kept, "k2", null).expectStatus().isAccepted();

        saga.cancel(cancelled, payment);
        saga.keep(kept, "INV-BUS-0021");

        Booking first = settled(cancelled);
        assertThat(first.status()).isEqualTo("CANCELLED");
        assertThat(first.paymentId()).isEqualTo(payment.toString());
        assertThat(first.cancellationReason()).isEqualTo("CUSTOMER");
        Booking second = settled(kept);
        assertThat(second.status()).isEqualTo("CONFIRMED");
        assertThat(second.cancellationReason()).isNull();
        assertThat(eventsOf(cancelled, BookingEventType.CANCELLED)).hasSize(1);
        assertThat(eventsOf(kept, BookingEventType.CANCEL_REJECTED)).hasSize(1);
        expectError(cancel(ayse, cancelled, "k3", null), 409, "BKG-BUS-0008");
    }

    /** Sağlayıcı etkinliği iptal etti: etkinliğin onaylı rezervasyonları iptale girer, ödeme bekleyen dokunulmaz. */
    @Test
    void aCancelledEventCancelsItsConfirmedBookings() throws Exception {
        String confirmed = confirmed();
        String pending = placed();
        String other = confirmedOn(UUID.randomUUID());

        kafka.send(
                        CATALOG,
                        event.toString(),
                        CatalogEvent.newBuilder()
                                .setEventId(UUID.randomUUID().toString())
                                .setType(CatalogEventType.EVENT_CANCELLED)
                                .setOccurredAt(Instant.now())
                                .setProviderId(UUID.randomUUID().toString())
                                .setResourceId(UUID.randomUUID().toString())
                                .setEvent(new CatalogEntry(
                                        event.toString(),
                                        "Konser",
                                        Instant.now().plusSeconds(86_400),
                                        Instant.now().plusSeconds(90_000),
                                        CatalogEntryStatus.CANCELLED,
                                        2L))
                                .build())
                .get(10, TimeUnit.SECONDS);

        Booking cancelling = settledFrom(confirmed, "CONFIRMED");
        assertThat(cancelling.status()).isEqualTo("CANCELLING");
        assertThat(cancelling.cancellationReason()).isEqualTo("EVENT_CANCELLED");
        assertThat(eventsOf(confirmed, BookingEventType.CANCEL_REQUESTED))
                .singleElement()
                .extracting(BookingEvent::getCancellation)
                .isEqualTo(CancellationReason.EVENT_CANCELLED);
        assertThat(stored(pending)).isEqualTo("PENDING_PAYMENT -");
        assertThat(stored(other)).isEqualTo("CONFIRMED -");
    }

    private String placed() {
        return placedOn(event);
    }

    private String placedOn(UUID eventId) {
        UUID hold = inventory.held(ayseId, "750.00", Instant.now().plusSeconds(600));
        Booking booking = client.post()
                .uri("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("kind", "SLOT", "holdId", hold, "eventId", eventId))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Booking.class)
                .getResponseBody();
        return Objects.requireNonNull(booking).id();
    }

    /** Ayşe'nin onaylı rezervasyonu: ödeme istendi, saga onayladı. */
    private String confirmed() throws InterruptedException {
        return confirmedOn(event);
    }

    private String confirmedOn(UUID eventId) throws InterruptedException {
        String id = placedOn(eventId);
        client.post()
                .uri("/api/v1/bookings/{id}/payment", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("paymentMethod", "card"))
                .headers(headers -> {
                    headers.setBearerAuth(ayse);
                    headers.set("Idempotency-Key", run + id);
                })
                .exchange()
                .expectStatus()
                .isAccepted();
        saga.confirm(id, payment);
        assertThat(settledFrom(id, "PAYING").status()).isEqualTo("CONFIRMED");
        return id;
    }

    private RestTestClient.ResponseSpec cancel(String token, String id, String key, @Nullable String ifMatch) {
        return client.post()
                .uri("/api/v1/bookings/{id}/cancel", id)
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    headers.set("Idempotency-Key", run + key);
                    if (ifMatch != null) {
                        headers.setIfMatch(ifMatch);
                    }
                })
                .exchange();
    }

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
        return jdbc.sql("select status || ' ' || coalesce(cancellation_reason, '-') from booking"
                        + " where id = cast(:id as uuid)")
                .param("id", id)
                .query(String.class)
                .single();
    }

    private Booking settled(String id) throws InterruptedException {
        return settledFrom(id, "CANCELLING");
    }

    /** Olay ya da komut işlenene kadar: rezervasyon verilen durumdan ayrılınca. */
    private Booking settledFrom(String id, String status) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline) && stored(id).startsWith(status)) {
            Thread.sleep(100);
        }
        return polled(id);
    }

    /** Rezervasyonun verilen türdeki olayları; yeni bir tüketici grubuyla topic'in başından, en çok {@link #WAIT}. */
    private List<BookingEvent> eventsOf(String id, BookingEventType type) {
        List<BookingEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        try (Consumer<?, ?> consumer =
                consumers.createConsumer("booking-cancel-it-" + UUID.randomUUID(), "booking-cancel-it", null)) {
            consumer.subscribe(List.of("booking.events"));
            while (Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (id.equals(record.key())
                            && record.value() instanceof BookingEvent event
                            && event.getType() == type) {
                        found.add(event);
                    }
                }
                if (!found.isEmpty() && Instant.now().isAfter(deadline.minusSeconds(8))) {
                    break;
                }
            }
        }
        return found;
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
