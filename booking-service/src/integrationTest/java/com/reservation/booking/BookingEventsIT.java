package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.platform.test.ReservationKafka;
import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Rezervasyon olayları, uçtan uca (ADR-0072): gerçek Kafka ve Apicurio Registry ({@link ReservationKafka}), Keycloak,
 * PostgreSQL; inventory sahte, saga'nın komutunu test gönderir. Olay topic'ten platformun tüketici ayarlarıyla (Avro, kayıt servisinden şema)
 * okunur: notification-service'in göreceği biçimde.
 *
 * <p>Topic uygulamanın bağlamı boyunca paylaşılır: her test yalnızca kendi rezervasyonunun anahtarına bakar.
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@AutoConfigureRestTestClient
@Import({FakeInventory.class, SagaCommands.class})
class BookingEventsIT {

    private static final int PORT = freePort();

    private static final Duration WAIT = Duration.ofSeconds(30);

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
    ConsumerFactory<?, ?> consumers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SagaCommands.Sender saga;

    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final UUID event = UUID.randomUUID();
    final String run = UUID.randomUUID() + "-";

    /**
     * Açılan ve ödenen rezervasyon: anahtarı rezervasyonun kimliği olan üç olay, sırayla CREATED, PAYMENT_REQUESTED
     * (ADR-0074) ve satış olayından sonra CONFIRMED. Olay sağlayıcıyı, ayırmayı ve fiyatı taşır; müşteriyi yalnızca
     * kimliğiyle (ADR-0108). Ödeme isteği yöntemi ve payment'ın anahtarını taşır; öbürleri taşımaz.
     */
    @Test
    void aPaidBookingIsPublishedAsCreatedRequestedThenConfirmed() {
        UUID hold = inventory.held(ayseId, "750.00", Instant.now().plusSeconds(600));
        String id = place(hold);
        assertThat(pay(id).status()).isEqualTo("PAYING");
        UUID payment = UUID.randomUUID();
        saga.confirm(id, payment);

        List<BookingEvent> events = eventsOf(id, 3);

        assertThat(events)
                .extracting(BookingEvent::getType)
                .containsExactly(
                        BookingEventType.CREATED, BookingEventType.PAYMENT_REQUESTED, BookingEventType.CONFIRMED);
        assertThat(events).extracting(BookingEvent::getEventId).doesNotHaveDuplicates();
        assertThat(events).allSatisfy(published -> {
            assertThat(published.getBookingId()).isEqualTo(id);
            assertThat(published.getCustomerId()).isEqualTo(ayseId.toString());
            assertThat(published.getProviderId()).isEqualTo(FakeInventory.PROVIDER.toString());
            assertThat(published.getAllocation()).isEqualTo(new SlotAllocation(event.toString(), hold.toString()));
            assertThat(published.getPrice().getAmount()).isEqualTo(new BigDecimal("750.00"));
            assertThat(published.getPrice().getCurrency()).isEqualTo("TRY");
            assertThat(published.toString()).as("ADR-0108: olay adres taşımaz").doesNotContain("@");
        });
        // ADR-0108: müşterinin token'ında adresi var, ama ne satırda ne outbox'ta kalır.
        assertThat(jdbc.sql("select b::text from booking b where id = :id")
                        .param("id", UUID.fromString(id))
                        .query(String.class)
                        .single())
                .doesNotContain("@");
        assertThat(jdbc.sql("select payload from outbox_event where message_key = :id")
                        .param("id", id)
                        .query(byte[].class)
                        .list())
                .hasSize(3)
                .allSatisfy(payload ->
                        assertThat(new String(payload, StandardCharsets.UTF_8)).doesNotContain("@"));
        PaymentRequest request = Objects.requireNonNull(events.get(1).getPayment());
        assertThat(request.getMethod()).isEqualTo("card");
        // Müşterinin anahtarı payment'a olduğu gibi gitmez: rezervasyondan türetilmiş bir UUID.
        assertThat(UUID.fromString(request.getRequestKey())).isNotNull();
        assertThat(events.get(0).getPayment()).isNull();
        assertThat(events.get(2).getPayment()).isNull();
    }

    /**
     * Üretici şemayı ilk yayında kaydeder (auto-register): kayıt servisinde topic'in değer şeması
     * ({@code booking.events-value}, TopicIdStrategy) vardır; FULL_TRANSITIVE kuralı ondan sonraki sürümlere uygulanır.
     */
    @Test
    void theSchemaIsRegisteredAtTheFirstEvent() throws IOException, InterruptedException {
        String id = place(inventory.held(ayseId, "100.00", Instant.now().plusSeconds(600)));
        eventsOf(id, 1);

        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> artifact = http.send(
                    HttpRequest.newBuilder(URI.create(
                                    ReservationKafka.registryUrl() + "/groups/default/artifacts/booking.events-value"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(artifact.statusCode()).isEqualTo(200);
            assertThat(artifact.body()).contains("\"artifactType\":\"AVRO\"");
        }
    }

    /** Rezervasyonun olayları, yayın sırasıyla; yeni bir tüketici grubuyla topic'in başından. */
    private List<BookingEvent> eventsOf(String bookingId, int expected) {
        List<BookingEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer =
                consumers.createConsumer("booking-events-it-" + UUID.randomUUID(), "booking-events-it", null)) {
            consumer.subscribe(List.of("booking.events"));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (bookingId.equals(record.key())) {
                        found.add((BookingEvent) Objects.requireNonNull(record.value()));
                    }
                }
            }
        }
        assertThat(found).as("booking.events, anahtar %s", bookingId).hasSize(expected);
        return found;
    }

    private String place(UUID hold) {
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
        return Objects.requireNonNull(booking).id();
    }

    private Booking pay(String id) {
        Booking booking = client.post()
                .uri("/api/v1/bookings/{id}/payment", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("paymentMethod", "card"))
                .headers(headers -> {
                    headers.setBearerAuth(ayse);
                    headers.set("Idempotency-Key", run + id);
                })
                .exchange()
                .expectStatus()
                .isAccepted()
                .returnResult(Booking.class)
                .getResponseBody();
        return Objects.requireNonNull(booking);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
