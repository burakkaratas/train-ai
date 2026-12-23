package com.reservation.booking.adapter.out.messaging;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.HoldRef;
import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Rezervasyondan olaya (ADR-0072), elle (ADR-0071'in eşleme kararı). Olayın türü rezervasyonun durumundan: açıldı,
 * ödeme istendi (ADR-0074), ödendi ve satıldı, satılamadı, süresi doldu.
 */
final class BookingEventMapper {

    /** Kayıt servisine kayıtlı şemanın tutar ölçeği (decimal(12, 2)); veritabanındaki sütunla aynı. */
    static final int AMOUNT_SCALE = 2;

    /** Kullanıcı dil seçmediyse (Keycloak'ın varsayılan dili, ADR-0034). */
    static final String DEFAULT_LOCALE = "tr";

    private BookingEventMapper() {}

    static BookingEvent toEvent(Booking booking, UUID eventId, Instant occurredAt) {
        return toEvent(booking, eventId, occurredAt, null);
    }

    /** {@code payment}: yalnızca ödeme isteğinde ({@code PAYMENT_REQUESTED}) dolu. */
    static BookingEvent toEvent(Booking booking, UUID eventId, Instant occurredAt, @Nullable PaymentRequest payment) {
        String locale = booking.contact().locale();
        return BookingEvent.newBuilder()
                .setEventId(eventId.toString())
                .setType(type(booking.status()))
                .setOccurredAt(occurredAt)
                .setBookingId(booking.id().value().toString())
                .setCustomerId(booking.customerId().toString())
                .setProviderId(booking.providerId().toString())
                .setAllocation(allocation(booking.hold()))
                .setPrice(new Money(
                        booking.price().amount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                        booking.price().currency().getCurrencyCode()))
                .setExpiresAt(booking.expiresAt())
                .setRecipient(new Recipient(booking.contact().email(), locale == null ? DEFAULT_LOCALE : locale))
                .setPayment(payment)
                .setVersion(booking.version())
                .build();
    }

    private static BookingEventType type(BookingStatus status) {
        return switch (status) {
            case PENDING_PAYMENT -> BookingEventType.CREATED;
            case PAYING -> BookingEventType.PAYMENT_REQUESTED;
            case CONFIRMED -> BookingEventType.CONFIRMED;
            case FAILED -> BookingEventType.FAILED;
            case EXPIRED -> BookingEventType.EXPIRED;
        };
    }

    private static Object allocation(HoldRef hold) {
        return switch (hold) {
            case HoldRef.Slot slot ->
                new SlotAllocation(slot.eventId().toString(), slot.holdId().toString());
            case HoldRef.Quantity quantity ->
                new QuantityAllocation(
                        quantity.eventId().toString(),
                        quantity.section(),
                        quantity.holdId().toString());
            case HoldRef.Range range ->
                new RangeAllocation(
                        range.resourceId().toString(), range.holdId().toString());
        };
    }
}
