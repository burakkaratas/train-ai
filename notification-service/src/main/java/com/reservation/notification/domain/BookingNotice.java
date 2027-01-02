package com.reservation.notification.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Rezervasyonun durum değişikliğinden doğan bildirim (ADR-0072).
 *
 * @param eventId olayın kimliği: aynı olay ikinci kez gelirse (yeniden deneme, yeniden yayın) bildirim tekrarlanmaz
 * @param customerId alıcının kimliği; adresi bildirimde taşınmaz (ADR-0108)
 * @param cancellation iptalin nedeni (ADR-0094): yalnızca iptal bildirimlerinde
 */
public record BookingNotice(
        UUID eventId,
        NoticeType type,
        UUID bookingId,
        UUID customerId,
        Allocation allocation,
        BigDecimal amount,
        Currency currency,
        Instant expiresAt,
        @Nullable CancellationReason cancellation)
        implements Notice {

    public BookingNotice {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
