package com.reservation.saga.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code booking.events}'ten ödeme isteği (ADR-0076): {@code PAYMENT_REQUESTED} saga'yı açar. Olay rezervasyonun
 * tamamını taşır; saga onu görüntü olarak saklar. Diğer türler (açıldı, sonuçlar, süre doldu) saga'nın işi değil.
 */
@Component
class BookingEventListener {

    static final String TOPIC = "booking.events";

    private final Sagas sagas;

    BookingEventListener(Sagas sagas) {
        this.sagas = sagas;
    }

    @KafkaListener(topics = TOPIC)
    void on(BookingEvent event) {
        PaymentRequest payment = event.getPayment();
        if (event.getType() != BookingEventType.PAYMENT_REQUESTED || payment == null) {
            return;
        }
        sagas.start(snapshot(event, payment));
    }

    static BookingSnapshot snapshot(BookingEvent event, PaymentRequest payment) {
        return new BookingSnapshot(
                uuid(event.getBookingId()),
                uuid(event.getCustomerId()),
                uuid(event.getProviderId()),
                event.getPrice().getAmount(),
                event.getPrice().getCurrency(),
                payment.getMethod(),
                payment.getRequestKey(),
                allocation(event.getAllocation()));
    }

    private static Allocation allocation(Object allocation) {
        return switch (allocation) {
            case SlotAllocation slot -> new Allocation.Slot(uuid(slot.getEventId()), uuid(slot.getHoldId()));
            case QuantityAllocation quantity ->
                new Allocation.Quantity(uuid(quantity.getEventId()), quantity.getSection(), uuid(quantity.getHoldId()));
            case RangeAllocation range -> new Allocation.Range(uuid(range.getResourceId()), uuid(range.getHoldId()));
            // Üretilen sınıflar dışında bir nesne gelemez (deserializer şemanın birleşimini okur).
            default -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }

    private static UUID uuid(String value) {
        return UUID.fromString(value);
    }
}
