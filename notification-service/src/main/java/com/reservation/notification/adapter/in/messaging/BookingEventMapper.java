package com.reservation.notification.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.CancellationReason;
import com.reservation.notification.domain.NoticeType;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.Currency;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Olaydan bildirime (ADR-0072), elle. Bildirimi olmayan tür (ödeme ve iptal isteği) ve tanınmayan tür boş döner. */
final class BookingEventMapper {

    private BookingEventMapper() {}

    static Optional<BookingNotice> toNotice(BookingEvent event) {
        NoticeType type = switch (event.getType()) {
            case CREATED -> NoticeType.CREATED;
            case CONFIRMED -> NoticeType.CONFIRMED;
            case FAILED -> NoticeType.FAILED;
            case EXPIRED -> NoticeType.EXPIRED;
            case CANCELLED -> NoticeType.CANCELLED;
            case CANCEL_REJECTED -> NoticeType.CANCEL_REJECTED;
            // Ödeme ve iptal isteği (ADR-0074, ADR-0094) saga'nın işi, müşteriye bildirim yok; sonucu bildirilir.
            case PAYMENT_REQUESTED, CANCEL_REQUESTED, UNKNOWN -> null;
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
                Locale.forLanguageTag(event.getRecipient().getLocale()),
                cancellation(event.getCancellation())));
    }

    /** Tanınmayan neden ({@code UNKNOWN}: yeni bir neden eklendi) nedensiz bildirim verir; metin genel cümleyi kullanır. */
    private static @Nullable CancellationReason cancellation(
            com.reservation.events.booking.@Nullable CancellationReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case CUSTOMER -> CancellationReason.CUSTOMER;
            case EVENT_CANCELLED -> CancellationReason.EVENT_CANCELLED;
            case RESOURCE_CLOSED -> CancellationReason.RESOURCE_CLOSED;
            case UNKNOWN -> null;
        };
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
