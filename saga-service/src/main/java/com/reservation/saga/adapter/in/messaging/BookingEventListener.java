package com.reservation.saga.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.CancellationReason;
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
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code booking.events}'ten istekler: {@code PAYMENT_REQUESTED} ödeme saga'sını (ADR-0076), {@code CANCEL_REQUESTED}
 * iptal saga'sını (ADR-0094) açar. Olay rezervasyonun tamamını taşır; saga onu görüntü olarak saklar. Diğer türler
 * (açıldı, sonuçlar, süre doldu) saga'nın işi değil.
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
        if (event.getType() == BookingEventType.PAYMENT_REQUESTED) {
            PaymentRequest payment = event.getPayment();
            if (payment != null) {
                sagas.start(snapshot(event, payment));
            }
        } else if (event.getType() == BookingEventType.CANCEL_REQUESTED) {
            String paymentId = event.getPaymentId();
            CancellationReason reason = event.getCancellation();
            if (paymentId != null && reason != null && reason != CancellationReason.UNKNOWN) {
                sagas.startCancellation(cancellationSnapshot(event), uuid(paymentId), reason.name());
            }
        }
    }

    static BookingSnapshot snapshot(BookingEvent event, PaymentRequest payment) {
        return snapshot(event, payment.getMethod(), payment.getRequestKey());
    }

    /** İptalin anahtarı rezervasyondan ve sürümünden: aynı geçişin olayı iki kez gelirse tek saga (ADR-0094). */
    static BookingSnapshot cancellationSnapshot(BookingEvent event) {
        return snapshot(event, null, "cancel:" + event.getBookingId() + ":" + event.getVersion());
    }

    private static BookingSnapshot snapshot(BookingEvent event, @Nullable String method, String requestKey) {
        return new BookingSnapshot(
                uuid(event.getBookingId()),
                uuid(event.getCustomerId()),
                uuid(event.getProviderId()),
                event.getPrice().getAmount(),
                event.getPrice().getCurrency(),
                method,
                requestKey,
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
