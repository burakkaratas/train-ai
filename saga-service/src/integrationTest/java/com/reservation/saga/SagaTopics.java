package com.reservation.saga;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.CancellationReason;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Katılımcıların olayları ve saga'nın komutları, testten (ADR-0076): test katılımcıların yerine olay yayınlar, saga'nın
 * komutlarını okur. Olay topic'lerini üreticileri açar; burada test açar.
 */
@TestConfiguration(proxyBeanMethods = false)
class SagaTopics {

    static final Duration WAIT = Duration.ofSeconds(30);

    @Bean
    NewTopic bookingEventsForTest() {
        return TopicBuilder.name("booking.events").partitions(3).build();
    }

    @Bean
    NewTopic paymentEventsForTest() {
        return TopicBuilder.name("payment.events").partitions(3).build();
    }

    @Bean
    NewTopic inventoryEventsForTest() {
        return TopicBuilder.name("inventory.events").partitions(3).build();
    }

    @Bean
    Participants participants(KafkaTemplate<String, Object> kafka, ConsumerFactory<?, ?> consumers) {
        return new Participants(kafka, consumers);
    }

    /** Katılımcıların yerine: olayları rezervasyonun anahtarıyla yayınlar, komutları anahtara göre okur. */
    static final class Participants {

        private final KafkaTemplate<String, Object> kafka;
        private final ConsumerFactory<?, ?> consumers;

        Participants(KafkaTemplate<String, Object> kafka, ConsumerFactory<?, ?> consumers) {
            this.kafka = kafka;
            this.consumers = consumers;
        }

        void paymentRequested(String booking, String requestKey) {
            send(
                    "booking.events",
                    booking,
                    new BookingEvent(
                            UUID.randomUUID().toString(),
                            BookingEventType.PAYMENT_REQUESTED,
                            Instant.now(),
                            booking,
                            UUID.randomUUID().toString(),
                            UUID.randomUUID().toString(),
                            new QuantityAllocation(
                                    UUID.randomUUID().toString(),
                                    "FLOOR",
                                    UUID.randomUUID().toString()),
                            new Money(new BigDecimal("480.00"), "TRY"),
                            Instant.now().plusSeconds(600),
                            new Recipient(null, "tr"),
                            new PaymentRequest("card", requestKey),
                            2L,
                            null,
                            null));
        }

        /** Onaylı rezervasyonun iptal isteği (ADR-0094): ödemesi ve nedeniyle; anahtar rezervasyondan ve sürümünden. */
        void cancelRequested(String booking, String payment, long version) {
            send(
                    "booking.events",
                    booking,
                    new BookingEvent(
                            UUID.randomUUID().toString(),
                            BookingEventType.CANCEL_REQUESTED,
                            Instant.now(),
                            booking,
                            UUID.randomUUID().toString(),
                            UUID.randomUUID().toString(),
                            new QuantityAllocation(
                                    UUID.randomUUID().toString(),
                                    "FLOOR",
                                    UUID.randomUUID().toString()),
                            new Money(new BigDecimal("480.00"), "TRY"),
                            Instant.now().plusSeconds(600),
                            new Recipient(null, "tr"),
                            null,
                            version,
                            payment,
                            CancellationReason.CUSTOMER));
        }

        void payment(String booking, PaymentEventType type, String payment, @Nullable String reason) {
            send(
                    "payment.events",
                    booking,
                    new PaymentEvent(
                            UUID.randomUUID().toString(),
                            type,
                            Instant.now(),
                            booking,
                            payment,
                            reason,
                            null,
                            null,
                            2L));
        }

        void sale(String booking, SaleEventType type, String payment) {
            send(
                    "inventory.events",
                    booking,
                    new SaleEvent(
                            UUID.randomUUID().toString(),
                            type,
                            Instant.now(),
                            booking,
                            payment,
                            UUID.randomUUID().toString(),
                            switch (type) {
                                case REJECTED -> "INV-BUS-0012";
                                case RELEASE_REJECTED -> "INV-BUS-0021";
                                default -> null;
                            },
                            null,
                            null));
        }

        /** Topic'te rezervasyonun komutları, yayın sırasıyla; yeni bir tüketici grubuyla başından. */
        <T> List<T> commands(String topic, String booking, Class<T> type, int expected) {
            return commands(topic, booking, type, expected, WAIT);
        }

        /** Aynısı, {@code wait} kadar: gelmemesi beklenen komut için kısa pencere. */
        <T> List<T> commands(String topic, String booking, Class<T> type, int expected, Duration wait) {
            List<T> found = new ArrayList<>();
            Instant deadline = Instant.now().plus(wait);
            try (Consumer<?, ?> consumer = consumers.createConsumer("saga-it-" + UUID.randomUUID(), "saga-it", null)) {
                consumer.subscribe(List.of(topic));
                while (found.size() < expected && Instant.now().isBefore(deadline)) {
                    for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                        if (booking.equals(record.key())) {
                            found.add(type.cast(Objects.requireNonNull(record.value())));
                        }
                    }
                }
            }
            return found;
        }

        private void send(String topic, String key, SpecificRecord event) {
            try {
                kafka.send(topic, key, event).get(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IllegalStateException("Olay yayınlanamadı: " + topic, e);
            }
        }
    }
}
