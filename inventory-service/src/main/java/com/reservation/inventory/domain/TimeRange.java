package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Yarı açık zaman aralığı {@code [start, end)} (ADR-0034, ADR-0036): başlangıç dahil, bitiş dahil değil. 14:00-15:00 ile
 * 15:00-16:00 kesişmez; arka arkaya iki etkinlik aynı kaynakta olabilir. PostgreSQL'in {@code tstzrange}'i de varsayılan
 * olarak {@code [)}; iCalendar'da {@code DTEND} de aralığa dahil değildir (RFC 5545).
 *
 * <p>Boş aralık yok: bitiş başlangıçtan sonra olmalı, değilse 400 ({@code INV-VAL-0024}).
 */
public record TimeRange(Instant start, Instant end) {

    public TimeRange {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!end.isAfter(start)) {
            throw new ValidationException("INV-VAL-0024", start, end);
        }
    }

    /** İki aralık ortak bir an paylaşıyor mu? Bitişik aralıklar ({@code a.end == b.start}) kesişmez. */
    public boolean overlaps(TimeRange other) {
        return start.isBefore(other.end) && other.start.isBefore(end);
    }

    /** Sonu {@code extra} kadar uzamış aralık: etkinlik ve ardından kaynağın hazırlık süresi. */
    public TimeRange extendedBy(Duration extra) {
        return new TimeRange(start, end.plus(extra));
    }

    public Duration duration() {
        return Duration.between(start, end);
    }
}
