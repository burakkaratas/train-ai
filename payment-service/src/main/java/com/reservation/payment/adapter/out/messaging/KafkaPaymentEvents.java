package com.reservation.payment.adapter.out.messaging;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.payment.application.port.out.PaymentEvents;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Ödeme olayları {@code payment.events}'e (ADR-0074). Anahtar rezervasyonun kimliği: aynı rezervasyonun ödeme olayları
 * aynı bölüme düşer, tüketici sırayla okur (alındı, sonra iade edildi).
 *
 * <p>Yayın beklenmez, booking'inki gibi (ADR-0072): hata geri çağrıda loglanır ({@code payment.event.publish}), olay
 * kaybolur. Sonucu booking'in süre aşımı işi HTTP ile sorar; kalıcı çözüm outbox (step-10).
 */
@Component
class KafkaPaymentEvents implements PaymentEvents {

    static final String TOPIC = "payment.events";

    private static final Logger LOG = LoggerFactory.getLogger(KafkaPaymentEvents.class);

    private final KafkaTemplate<String, PaymentEvent> kafka;
    private final KafkaPublishCircuit circuit;

    KafkaPaymentEvents(KafkaTemplate<String, PaymentEvent> kafka, KafkaPublishCircuit circuit) {
        this.kafka = kafka;
        this.circuit = circuit;
    }

    @Override
    public void publish(Payment payment, Instant occurredAt) {
        if (payment.status() == PaymentStatus.PENDING) {
            return;
        }
        PaymentEvent event = PaymentEventMapper.toEvent(payment, UUID.randomUUID(), occurredAt);
        CompletableFuture<?> _ = circuit.send(() -> kafka.send(TOPIC, event.getBookingId(), event))
                .whenComplete((_, failure) -> {
                    if (failure != null) {
                        LOG.atWarn()
                                .addKeyValue("event.action", "payment.event.publish")
                                .addKeyValue("booking.id", event.getBookingId())
                                .addKeyValue("payment.id", event.getPaymentId())
                                .addKeyValue(
                                        "payment.event.type", event.getType().name())
                                .setCause(failure)
                                .log("Payment event not published, it is lost");
                    }
                });
    }
}
