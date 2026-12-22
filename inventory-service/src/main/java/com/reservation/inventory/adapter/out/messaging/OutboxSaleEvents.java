package com.reservation.inventory.adapter.out.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Satış olayları {@code inventory.events}'e (ADR-0074), outbox üzerinden (ADR-0075). Anahtar rezervasyonun kimliği: aynı
 * rezervasyonun olayları aynı bölüme düşer. Olay çağıranın işleminde {@code outbox_event}'e yazılır, platformun
 * yayınlayıcısı commit'ten sonra gönderir.
 */
@Component
class OutboxSaleEvents implements SaleEvents {

    static final String TOPIC = "inventory.events";

    private final Outbox outbox;

    OutboxSaleEvents(Outbox outbox) {
        this.outbox = outbox;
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
        outbox.add(TOPIC, event.getBookingId(), event);
    }
}
