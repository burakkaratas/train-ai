package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Koreografide inventory (ADR-0074), uçtan uca: gerçek Kafka ve Apicurio Registry, PostgreSQL, Redis. Rezervasyonun
 * ayırması {@code booking.events}'ten öğrenilir; para alınınca ({@code payment.events}, CAPTURED) tutma müşteri adına
 * satılır, sonuç {@code inventory.events}'e yayınlanır.
 *
 * <p>Topic'ler uygulamanın bağlamı boyunca paylaşılır: her test yalnızca kendi rezervasyonunun anahtarına bakar.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(BookingSaleIT.Topics.class)
class BookingSaleIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    record Hold(String id) {}

    /** Topic'leri üreticileri (booking, payment) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic bookingEventsForTest() {
            return TopicBuilder.name("booking.events").partitions(3).build();
        }

        @Bean
        NewTopic paymentEventsForTest() {
            return TopicBuilder.name("payment.events").partitions(3).build();
        }
    }

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcTemplate database;

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final String booking = UUID.randomUUID().toString();
    final String payment = UUID.randomUUID().toString();

    String event;

    @BeforeEach
    void publishedEvent() {
        event = TestEvents.publishedWithStanding(client, orhan);
    }

    @Test
    void aPaidBookingIsSold() throws Exception {
        String hold = held(2);
        created(hold);

        captured();

        SaleEvent sold = salesOf(1).getFirst();
        assertThat(sold.getType()).isEqualTo(SaleEventType.SOLD);
        assertThat(sold.getPaymentId()).isEqualTo(payment);
        assertThat(sold.getHoldId()).isEqualTo(hold);
        assertThat(sold.getRejection()).isNull();
        assertThat(soldInPool()).isEqualTo(2);
    }

    /** Para alındı ama tutma yok (düştü ya da hiç olmadı): REJECTED, nedeniyle; payment iade eder. */
    @Test
    void aLostHoldIsRejected() throws Exception {
        created(UUID.randomUUID().toString());

        captured();

        SaleEvent rejected = salesOf(1).getFirst();
        assertThat(rejected.getType()).isEqualTo(SaleEventType.REJECTED);
        assertThat(rejected.getRejection()).isEqualTo("INV-BUS-0012");
        assertThat(soldInPool()).isZero();
    }

    /**
     * Olaylar en az bir kez gelir: rezervasyonun iki olayı (CREATED, PAYMENT_REQUESTED) aynı ayırmayı yazar, iki kez gelen
     * ödeme tutmayı bir kez satar; ikinci satış aynı satışı döner, yeniden yayınlanır.
     */
    @Test
    void repeatedEventsSellOnce() throws Exception {
        String hold = held(3);
        created(hold);
        created(hold);

        captured();
        salesOf(1);
        captured();

        assertThat(salesOf(2)).extracting(SaleEvent::getType).containsOnly(SaleEventType.SOLD);
        assertThat(soldInPool()).isEqualTo(3);
        assertThat(allocations()).isEqualTo(1);
    }

    private String held(int quantity) {
        Hold hold = client.post()
                .uri("/api/v1/events/{id}/sections/SAHA/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("quantity", quantity))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Hold.class)
                .getResponseBody();
        return Objects.requireNonNull(hold).id();
    }

    private void created(String hold) throws Exception {
        send(
                "booking.events",
                new BookingEvent(
                        UUID.randomUUID().toString(),
                        BookingEventType.CREATED,
                        Instant.now(),
                        booking,
                        ayseId.toString(),
                        UUID.randomUUID().toString(),
                        new QuantityAllocation(event, "SAHA", hold),
                        new Money(new BigDecimal("300.00"), "TRY"),
                        Instant.now().plusSeconds(600),
                        new Recipient(null, "tr"),
                        null));
        // Topic'ler arası sıra yok: ödeme ayırmadan önce gelirse dinleyici yeniden dener (INV-SYS-0002). Gerçekte
        // rezervasyon ödemeden çok önce açılır; test beklemeyi sıraya bırakmaz.
        Instant deadline = Instant.now().plus(WAIT);
        while (allocations() == 0 && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
        }
        assertThat(allocations()).as("booking_allocation, %s", booking).isEqualTo(1);
    }

    private int allocations() {
        Integer count = database.queryForObject(
                "select count(*) from booking_allocation where booking_id = ?",
                Integer.class,
                UUID.fromString(booking));
        return count == null ? 0 : count;
    }

    private void captured() throws Exception {
        send(
                "payment.events",
                new PaymentEvent(
                        UUID.randomUUID().toString(),
                        PaymentEventType.CAPTURED,
                        Instant.now(),
                        booking,
                        payment,
                        null));
    }

    private void send(String topic, SpecificRecord value) throws Exception {
        kafka.send(topic, booking, value).get(10, TimeUnit.SECONDS);
    }

    private int soldInPool() {
        Integer sold = database.queryForObject(
                "select sold from event_pool where event_id = ? and section = 'SAHA'",
                Integer.class,
                UUID.fromString(event));
        return sold == null ? 0 : sold;
    }

    /** Rezervasyonun satış olayları, yayın sırasıyla; yeni bir tüketici grubuyla topic'in başından. */
    private List<SaleEvent> salesOf(int expected) {
        List<SaleEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer =
                consumers.createConsumer("booking-sale-it-" + UUID.randomUUID(), "booking-sale-it", null)) {
            consumer.subscribe(List.of("inventory.events"));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (booking.equals(record.key())) {
                        found.add((SaleEvent) Objects.requireNonNull(record.value()));
                    }
                }
            }
        }
        assertThat(found).as("inventory.events, anahtar %s", booking).hasSize(expected);
        return found;
    }
}
