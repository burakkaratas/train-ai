package com.reservation.notification.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.NoticeType;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.Currency;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Olaydan bildirime (ADR-0072), elle. Bildirimi olmayan tür (ödeme isteği) ve tanınmayan tür boş döner. */
final class BookingEventMapper {

    private BookingEventMapper() {}

    static Optional<BookingNotice> toNotice(BookingEvent event) {
        NoticeType type = switch (event.getType()) {
            case CREATED -> NoticeType.CREATED;
            case CONFIRMED -> NoticeType.CONFIRMED;
            case FAILED -> NoticeType.FAILED;
            case EXPIRED -> NoticeType.EXPIRED;
            // Ödeme isteği (ADR-0074) payment'ın işi, müşteriye bildirim yok; sonucu (CONFIRMED, FAILED) bildirilir.
            case PAYMENT_REQUESTED, UNKNOWN -> null;
        };
        if (type == null) {
            return Optional.empty();
        }
        return Optional.of(new BookingNotice(
                UUID.fromString(event.getEventId()),
                type,
                UUID.fromString(event.getBookingId()),
                allocation(event.getAllocation()),
                event.getPrice().getAmount(),
                Currency.getInstance(event.getPrice().getCurrency()),
                event.getExpiresAt(),
                event.getRecipient().getEmail(),
                Locale.forLanguageTag(event.getRecipient().getLocale())));
    }

    /** Şemanın birleşimi ({@code allocation}): üç kayıttan biri; başkası şemaya aykırı, okunurken düşer. */
    private static Allocation allocation(Object allocation) {
        return switch (allocation) {
            case SlotAllocation slot -> new Allocation.Slot(UUID.fromString(slot.getEventId()));
            case QuantityAllocation quantity ->
                new Allocation.Quantity(UUID.fromString(quantity.getEventId()), quantity.getSection());
            case RangeAllocation range -> new Allocation.Range(UUID.fromString(range.getResourceId()));
            // Üretilen sınıflar dışında bir nesne gelemez (deserializer şemanın birleşimini okur).
            default -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }
}
