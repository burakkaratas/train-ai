package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Dönüşüm hunisi (ADR-0083): aralıkta her duruma geçen rezervasyon sayısı. Açıldı ({@code PENDING_PAYMENT}) → ödeme
 * istendi ({@code PAYING}) → onaylandı; dallar süresi doldu ve reddedildi. Bir rezervasyon bir durumu aralıkta kaç kez
 * görürse görsün bir sayılır (ret sonrası yeniden açılış dahil).
 *
 * @param asOf verinin rezervasyonlar için hangi ana kadar olduğu
 */
public record Funnel(
        Map<BookingStatus, Long> byStatus, @Nullable Instant asOf) {

    public Funnel {
        byStatus = Map.copyOf(byStatus);
    }

    /** Duruma geçen rezervasyon sayısı; hiç yoksa 0. */
    public long count(BookingStatus status) {
        return byStatus.getOrDefault(status, 0L);
    }
}
