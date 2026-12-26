package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * booking olayından değişikliğe (ADR-0082), elle (ADR-0071). Olayın türü değişikliğin sonucunu söyler; okuma modeli
 * durumu saklar. Alıcı (e-posta, dil) ve müşteri okunmaz: okuma modeline kişisel veri girmez (ADR-0078).
 */
final class BookingEventMapper {

    private BookingEventMapper() {}

    /** Tanınmayan türde ({@code UNKNOWN}) {@code null}. */
    static @Nullable BookingChange change(BookingEvent event) {
        BookingStatus status = status(event);
        if (status == null) {
            return null;
        }
        UUID booking = UUID.fromString(event.getBookingId());
        Object allocation = event.getAllocation();
        BookingRow state = new BookingRow(
                booking,
                UUID.fromString(event.getProviderId()),
                status,
                kind(allocation),
                eventId(allocation),
                allocation instanceof QuantityAllocation quantity ? quantity.getSection() : null,
                allocation instanceof RangeAllocation range ? UUID.fromString(range.getResourceId()) : null,
                event.getPrice().getAmount(),
                event.getPrice().getCurrency(),
                createdAt(booking),
                event.getExpiresAt(),
                event.getOccurredAt());
        return new BookingChange(state, event.getVersion(), UUID.fromString(event.getEventId()));
    }

    /**
     * Açılış anı rezervasyonun kimliğinden: UUIDv7'nin ilk 48 biti milisaniye (booking kimliği açılış anıyla üretir).
     * Olay açılış anını taşımaz; her olayda aynı çıkar.
     */
    static Instant createdAt(UUID booking) {
        if (booking.version() != 7) {
            throw new SystemException("RPT-SYS-0001", null, "bookingId", booking);
        }
        return Instant.ofEpochMilli(booking.getMostSignificantBits() >>> 16);
    }

    private static @Nullable BookingStatus status(BookingEvent event) {
        return switch (event.getType()) {
            case CREATED -> BookingStatus.PENDING_PAYMENT;
            case PAYMENT_REQUESTED -> BookingStatus.PAYING;
            case CONFIRMED -> BookingStatus.CONFIRMED;
            case FAILED -> BookingStatus.FAILED;
            case EXPIRED -> BookingStatus.EXPIRED;
            case CANCEL_REQUESTED -> BookingStatus.CANCELLING;
            case CANCELLED -> BookingStatus.CANCELLED;
            // İptal reddedildi (ADR-0094): rezervasyon onaylı kaldı, olayın sürümü onayı yeniden yazar.
            case CANCEL_REJECTED -> BookingStatus.CONFIRMED;
            case UNKNOWN -> null;
        };
    }

    private static AllocationKind kind(Object allocation) {
        return switch (allocation) {
            case SlotAllocation _ -> AllocationKind.SLOT;
            case QuantityAllocation _ -> AllocationKind.QUANTITY;
            case RangeAllocation _ -> AllocationKind.RANGE;
            default -> throw new SystemException("RPT-SYS-0001", null, "allocation", allocation.getClass());
        };
    }

    private static @Nullable UUID eventId(Object allocation) {
        return switch (allocation) {
            case SlotAllocation slot -> UUID.fromString(slot.getEventId());
            case QuantityAllocation quantity -> UUID.fromString(quantity.getEventId());
            default -> null;
        };
    }
}
