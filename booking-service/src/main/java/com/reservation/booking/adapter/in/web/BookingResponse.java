package com.reservation.booking.adapter.in.web;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.HoldKind;
import com.reservation.booking.domain.HoldRef;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir rezervasyon. Müşterinin kimliği yazılmaz: istemci zaten kendisi.
 *
 * @param providerId satan sağlayıcı (ADR-0057)
 * @param status okunduğu andaki durum: ödeme bekleyen rezervasyonun tutması düştüyse {@code EXPIRED}
 * @param expiresAt ödeme bu ana kadar; sonra tutma düşer
 */
record BookingResponse(
        UUID id,

        @Schema(
                description = "Satan sağlayıcı (ADR-0057): slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın"
                        + " sahibi. step-05.15'ten önce açılmış rezervasyonda doldurulana kadar yok.")
        @Nullable
        UUID providerId,

        HoldKind kind,
        UUID holdId,
        @Nullable UUID eventId,
        @Nullable String section,
        @Nullable UUID resourceId,
        PriceResponse price,
        BookingStatus status,
        Instant expiresAt,
        Instant createdAt,

        @Schema(description = "payment-service'teki ödeme: CONFIRMED ve FAILED rezervasyonlarda") @Nullable
        UUID paymentId) {

    static BookingResponse from(Booking booking, Instant now) {
        HoldRef hold = booking.hold();
        return new BookingResponse(
                booking.id().value(),
                booking.providerId(),
                hold.kind(),
                hold.holdId(),
                switch (hold) {
                    case HoldRef.Slot slot -> slot.eventId();
                    case HoldRef.Quantity quantity -> quantity.eventId();
                    case HoldRef.Range range -> null;
                },
                hold instanceof HoldRef.Quantity quantity ? quantity.section() : null,
                hold instanceof HoldRef.Range range ? range.resourceId() : null,
                PriceResponse.from(booking.price()),
                booking.statusAt(now),
                booking.expiresAt(),
                booking.createdAt(),
                booking.paymentId());
    }
}
