package com.ticketing.event.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Etkinlik (aggregate root). Değişmez (immutable): her komut, değişmiş yeni bir {@code Event} döner.
 *
 * <p>İş kuralları burada, düz Java ile yazılır; Spring veya veritabanı bilmez (ADR-0010). Kurallar:
 *
 * <ul>
 *   <li>Ad ve mekân boş olamaz, kapasite pozitiftir.
 *   <li>Başlangıç zamanı gelecekte olmalıdır (oluşturma ve erteleme).
 *   <li>Sadece taslak (DRAFT) etkinlik yayınlanır.
 *   <li>İptal edilmiş etkinlik değiştirilemez.
 * </ul>
 *
 * <p>GEÇİCİ: Kural ihlalleri şimdilik JDK exception'larıyla bildiriliyor ({@code IllegalArgumentException},
 * {@code IllegalStateException}). step-01.17'de kodlu ve i18n destekli {@code ValidationException} ve
 * {@code BusinessException}'a geçilecek.
 */
public record Event(EventId id, String name, String venue, Instant startsAt, int capacity, EventStatus status) {

    public Event {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(status, "status");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name boş olamaz");
        }
        if (venue.isBlank()) {
            throw new IllegalArgumentException("venue boş olamaz");
        }
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity pozitif olmalı: " + capacity);
        }
    }

    /** Yeni bir taslak etkinlik. {@code now}, saat dışarıdan verilir: test edilebilirlik için {@code Clock} kullanılmaz. */
    public static Event draft(EventId id, String name, String venue, Instant startsAt, int capacity, Instant now) {
        requireFuture(startsAt, now);
        return new Event(id, name, venue, startsAt, capacity, EventStatus.DRAFT);
    }

    public Event publish() {
        if (status != EventStatus.DRAFT) {
            throw new IllegalStateException("Sadece taslak etkinlik yayınlanabilir, durum: " + status);
        }
        return withStatus(EventStatus.PUBLISHED);
    }

    public Event reschedule(Instant newStartsAt, Instant now) {
        requireNotCancelled();
        requireFuture(newStartsAt, now);
        return new Event(id, name, venue, newStartsAt, capacity, status);
    }

    public Event cancel() {
        requireNotCancelled();
        return withStatus(EventStatus.CANCELLED);
    }

    private Event withStatus(EventStatus newStatus) {
        return new Event(id, name, venue, startsAt, capacity, newStatus);
    }

    private void requireNotCancelled() {
        if (status == EventStatus.CANCELLED) {
            throw new IllegalStateException("İptal edilmiş etkinlik değiştirilemez");
        }
    }

    private static void requireFuture(Instant startsAt, Instant now) {
        if (!startsAt.isAfter(now)) {
            throw new IllegalArgumentException("Başlangıç zamanı gelecekte olmalı: " + startsAt);
        }
    }
}
