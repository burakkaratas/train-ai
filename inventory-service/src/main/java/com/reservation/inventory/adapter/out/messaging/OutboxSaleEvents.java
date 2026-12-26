package com.reservation.inventory.adapter.out.messaging;

import com.reservation.events.inventory.QuantitySold;
import com.reservation.events.inventory.RangeSold;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.inventory.SectionUnits;
import com.reservation.events.inventory.SlotsSold;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.SoldUnits;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Satış ve geri alma olayları {@code inventory.events}'e (ADR-0074, ADR-0094), outbox üzerinden (ADR-0075). Anahtar rezervasyonun kimliği: aynı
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
    public void sold(
            BookingAllocation allocation, ProviderId provider, SoldUnits units, UUID paymentId, Instant occurredAt) {
        send(soldEvent(allocation, provider, units, paymentId, occurredAt));
    }

    @Override
    public void rejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt) {
        send(event(SaleEventType.REJECTED, allocation, paymentId, rejection, occurredAt)
                .build());
    }

    @Override
    public void released(
            BookingAllocation allocation,
            ProviderId provider,
            @Nullable SoldUnits units,
            UUID paymentId,
            Instant occurredAt) {
        send(event(SaleEventType.RELEASED, allocation, paymentId, null, occurredAt)
                .setProviderId(provider.value().toString())
                .setSold(units == null ? null : units(units))
                .build());
    }

    @Override
    public void releaseRejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt) {
        send(event(SaleEventType.RELEASE_REJECTED, allocation, paymentId, rejection, occurredAt)
                .build());
    }

    /** Satış: sağlayıcı ve satılan, ayırma türüne göre (ADR-0083). */
    static SaleEvent soldEvent(
            BookingAllocation allocation, ProviderId provider, SoldUnits units, UUID paymentId, Instant occurredAt) {
        return event(SaleEventType.SOLD, allocation, paymentId, null, occurredAt)
                .setProviderId(provider.value().toString())
                .setSold(units(units))
                .build();
    }

    /** Olaya eşleme, elle (ADR-0071). */
    static SaleEvent.Builder event(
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
                .setRejection(rejection);
    }

    private static Object units(SoldUnits units) {
        return switch (units) {
            case SoldUnits.Slots slots ->
                new SlotsSold(
                        slots.event().value().toString(),
                        slots.bySection().entrySet().stream()
                                .map(entry -> new SectionUnits(entry.getKey().value(), entry.getValue()))
                                .toList());
            case SoldUnits.Quantity quantity ->
                new QuantitySold(
                        quantity.event().value().toString(), quantity.section().value(), quantity.quantity());
            case SoldUnits.Range range ->
                new RangeSold(
                        range.resource().value().toString(),
                        range.range().start(),
                        range.range().end());
        };
    }

    private void send(SaleEvent event) {
        outbox.add(TOPIC, event.getBookingId(), event);
    }
}
