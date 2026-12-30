package com.reservation.notification.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Rezervasyonun durum değişikliğinden doğan bildirim (ADR-0072).
 *
 * @param eventId olayın kimliği: aynı olay ikinci kez gelirse (yeniden deneme, yeniden yayın) bildirim tekrarlanmaz
 * @param email alıcı; yoksa bildirim gönderilmez. Kişisel veri: {@link #toString()} göstermez
 * @param cancellation iptalin nedeni (ADR-0094): yalnızca iptal bildirimlerinde
 * @param locale bildirimin dili
 */
public record BookingNotice(
        UUID eventId,
        NoticeType type,
        UUID bookingId,
        Allocation allocation,
        BigDecimal amount,
        Currency currency,
        Instant expiresAt,
        @Nullable String email,
        Locale locale,
        @Nullable CancellationReason cancellation)
        implements Notice {

    public BookingNotice {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(locale, "locale");
    }

    @Override
    public String toString() {
        return "BookingNotice[eventId=" + eventId + ", type=" + type + ", bookingId=" + bookingId + ", email="
                + (email == null ? "null" : "***") + ", locale=" + locale + "]";
    }
}
