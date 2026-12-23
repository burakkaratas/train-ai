package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Rezervasyon listesinin bir satırı: okuma modelindeki son durum (ADR-0081). Müşteri yok: okuma modeline kişisel veri
 * girmez (ADR-0078).
 *
 * @param eventId slot ve adet ayırmalarında etkinlik, aralıkta {@code null}
 * @param section adet ayırmasında bölüm, ötekilerde {@code null}
 * @param resourceId aralık ayırmasında kaynak, ötekilerde {@code null}
 * @param createdAt rezervasyonun açıldığı an; listenin sırası ve aralığın ölçütü
 * @param updatedAt son olayın anı
 */
public record BookingRow(
        UUID bookingId,
        UUID providerId,
        BookingStatus status,
        AllocationKind allocation,
        @Nullable UUID eventId,
        @Nullable String section,
        @Nullable UUID resourceId,
        BigDecimal amount,
        String currency,
        Instant createdAt,
        Instant expiresAt,
        Instant updatedAt) {

    /** Bu satırdan sonraki sayfanın imleci. */
    public BookingCursor cursor() {
        return new BookingCursor(createdAt, bookingId);
    }
}
