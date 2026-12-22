package com.reservation.booking;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.admin.NewTopic;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * payment'ın ve inventory'nin olayları (ADR-0074), testten: koreografide booking'in sonucu öğrendiği tek yol. Topic'leri
 * üreticileri açar; burada test açar.
 */
@TestConfiguration(proxyBeanMethods = false)
class SagaEvents {

    static final String PAYMENT_EVENTS = "payment.events";
    static final String INVENTORY_EVENTS = "inventory.events";

    @Bean
    NewTopic paymentEventsForTest() {
        return TopicBuilder.name(PAYMENT_EVENTS).partitions(3).build();
    }

    @Bean
    NewTopic inventoryEventsForTest() {
        return TopicBuilder.name(INVENTORY_EVENTS).partitions(3).build();
    }

    @Bean
    Publisher sagaEventPublisher(KafkaTemplate<String, Object> kafka) {
        return new Publisher(kafka);
    }

    /** Olayları üreticilerin anahtarıyla (rezervasyonun kimliği) yayınlar. */
    static final class Publisher {

        private final KafkaTemplate<String, Object> kafka;

        Publisher(KafkaTemplate<String, Object> kafka) {
            this.kafka = kafka;
        }

        void payment(PaymentEventType type, String booking, UUID payment, @Nullable String reason) {
            send(
                    PAYMENT_EVENTS,
                    booking,
                    new PaymentEvent(
                            UUID.randomUUID().toString(), type, Instant.now(), booking, payment.toString(), reason));
        }

        void sold(String booking, UUID payment, UUID hold) {
            send(
                    INVENTORY_EVENTS,
                    booking,
                    new SaleEvent(
                            UUID.randomUUID().toString(),
                            SaleEventType.SOLD,
                            Instant.now(),
                            booking,
                            payment.toString(),
                            hold.toString(),
                            null));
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
