package com.reservation.inventory.adapter.out.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Satış olayları {@code inventory.events}'e (ADR-0074). Anahtar rezervasyonun kimliği: aynı rezervasyonun olayları aynı
 * bölüme düşer. Yayın beklenmez, booking'inki gibi (ADR-0072): hata geri çağrıda loglanır
 * ({@code inventory.event.publish}), olay kaybolur; outbox step-10'da.
 */
@Component
class KafkaSaleEvents implements SaleEvents {

    static final String TOPIC = "inventory.events";

    private static final Logger LOG = LoggerFactory.getLogger(KafkaSaleEvents.class);

    private final KafkaTemplate<String, SaleEvent> kafka;
    private final KafkaPublishCircuit circuit;

    KafkaSaleEvents(KafkaTemplate<String, SaleEvent> kafka, KafkaPublishCircuit circuit) {
        this.kafka = kafka;
        this.circuit = circuit;
    }

    @Override
    public void sold(BookingAllocation allocation, UUID paymentId, Instant occurredAt) {
        send(event(SaleEventType.SOLD, allocation, paymentId, null, occurredAt));
    }

    @Override
    public void rejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt) {
        send(event(SaleEventType.REJECTED, allocation, paymentId, rejection, occurredAt));
    }

    /** Olaya eşleme, elle (ADR-0071). */
    static SaleEvent event(
            SaleEventType type,
            BookingAllocation allocation,
            UUID paymentId,
            @Nullable String rejection,
            Instant occurredAt) {
        return SaleEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(occurredAt)
                .setBookingId(allocation.bookingId().toString())
                .setPaymentId(paymentId.toString())
                .setHoldId(allocation.holdId().value().toString())
                .setRejection(rejection)
                .build();
    }

    private void send(SaleEvent event) {
        CompletableFuture<?> _ = circuit.send(() -> kafka.send(TOPIC, event.getBookingId(), event))
                .whenComplete((_, failure) -> {
                    if (failure != null) {
                        LOG.atWarn()
                                .addKeyValue("event.action", "inventory.event.publish")
                                .addKeyValue("booking.id", event.getBookingId())
                                .addKeyValue("sale.event.type", event.getType().name())
                                .setCause(failure)
                                .log("Sale event not published, it is lost");
                    }
                });
    }
}
