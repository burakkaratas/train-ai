package com.reservation.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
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
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Koreografide payment (ADR-0074), uçtan uca: gerçek Kafka ve Apicurio Registry, PostgreSQL, benzetimli sağlayıcı.
 * booking'in ödeme isteği ({@code booking.events}) parayı alır, sonuç {@code payment.events}'e yayınlanır;
 * inventory'nin satamadığı ({@code inventory.events}) iade edilir.
 *
 * <p>Topic'ler uygulamanın bağlamı boyunca paylaşılır: her test yalnızca kendi rezervasyonunun anahtarına bakar.
 */
@SpringBootTest
@Import(PaymentEventsIT.Topics.class)
class PaymentEventsIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    /** Topic'leri üreticileri (booking, inventory) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic bookingEventsForTest() {
            return TopicBuilder.name("booking.events").partitions(3).build();
        }

        @Bean
        NewTopic inventoryEventsForTest() {
            return TopicBuilder.name("inventory.events").partitions(3).build();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    @Autowired
    JdbcClient jdbc;

    final String booking = UUID.randomUUID().toString();

    @Test
    void aRequestedPaymentIsCapturedAndPublished() throws Exception {
        requested("card", "key-" + booking);

        PaymentEvent captured = eventsOf(1).getFirst();

        assertThat(captured.getType()).isEqualTo(PaymentEventType.CAPTURED);
        assertThat(captured.getDeclineReason()).isNull();
        assertThat(stored()).containsExactly("CAPTURED key-" + booking);
        assertThat(captured.getPaymentId()).isEqualTo(paymentId());
    }

    @Test
    void aDeclinedRequestIsPublishedWithItsReason() throws Exception {
        requested("card-declined", "key-" + booking);

        PaymentEvent declined = eventsOf(1).getFirst();

        assertThat(declined.getType()).isEqualTo(PaymentEventType.DECLINED);
        assertThat(declined.getDeclineReason()).isEqualTo("CARD_DECLINED");
    }

    /** Sağlayıcıya ulaşılamadı: para alınmadı, FAILED; olay DLT'ye gitmez (yeniden deneme ikinci ödeme açardı). */
    @Test
    void anUnreachableProviderIsPublishedAsFailed() throws Exception {
        requested("card-unavailable", "key-" + booking);

        assertThat(eventsOf(1).getFirst().getType()).isEqualTo(PaymentEventType.FAILED);
        assertThat(stored()).containsExactly("FAILED key-" + booking);
    }

    /** İstek olayı en az bir kez gelir: ikincisi para almaz, sonucu yeniden yayınlar. */
    @Test
    void aRepeatedRequestIsNotChargedAgain() throws Exception {
        requested("card", "key-" + booking);
        eventsOf(1);
        requested("card", "key-" + booking);

        List<PaymentEvent> events = eventsOf(2);

        assertThat(events).extracting(PaymentEvent::getType).containsOnly(PaymentEventType.CAPTURED);
        assertThat(events).extracting(PaymentEvent::getPaymentId).containsOnly(paymentId());
        assertThat(events).extracting(PaymentEvent::getEventId).doesNotHaveDuplicates();
        assertThat(stored()).hasSize(1);
    }

    /** inventory satamadı: para iade edilir, REFUNDED yayınlanır (booking rezervasyonu FAILED yapar). */
    @Test
    void aRejectedSaleIsRefunded() throws Exception {
        requested("card", "key-" + booking);
        eventsOf(1);

        send(
                "inventory.events",
                new SaleEvent(
                        UUID.randomUUID().toString(),
                        SaleEventType.REJECTED,
                        Instant.now(),
                        booking,
                        paymentId(),
                        UUID.randomUUID().toString(),
                        "INV-BUS-0012"));

        assertThat(eventsOf(2).getLast().getType()).isEqualTo(PaymentEventType.REFUNDED);
        assertThat(stored()).containsExactly("REFUNDED key-" + booking);
    }

    private void requested(String method, String key) throws Exception {
        UUID hold = UUID.randomUUID();
        send(
                "booking.events",
                new BookingEvent(
                        UUID.randomUUID().toString(),
                        BookingEventType.PAYMENT_REQUESTED,
                        Instant.now(),
                        booking,
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(),
                        new SlotAllocation(UUID.randomUUID().toString(), hold.toString()),
                        new Money(new BigDecimal("480.00"), "TRY"),
                        Instant.now().plusSeconds(600),
                        new Recipient(null, "tr"),
                        new PaymentRequest(method, key)));
    }

    private void send(String topic, SpecificRecord event) throws Exception {
        kafka.send(topic, booking, event).get(10, TimeUnit.SECONDS);
    }

    private List<String> stored() {
        return jdbc.sql("select status || ' ' || request_key from payment where booking_id = cast(:id as uuid)")
                .param("id", booking)
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }

    private String paymentId() {
        return jdbc.sql("select cast(id as text) from payment where booking_id = cast(:id as uuid)")
                .param("id", booking)
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .single();
    }

    /** Rezervasyonun ödeme olayları, yayın sırasıyla; yeni bir tüketici grubuyla topic'in başından. */
    private List<PaymentEvent> eventsOf(int expected) {
        List<PaymentEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer =
                consumers.createConsumer("payment-events-it-" + UUID.randomUUID(), "payment-events-it", null)) {
            consumer.subscribe(List.of("payment.events"));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (booking.equals(record.key())) {
                        found.add((PaymentEvent) Objects.requireNonNull(record.value()));
                    }
                }
            }
        }
        assertThat(found).as("payment.events, anahtar %s", booking).hasSize(expected);
        return found;
    }
}
