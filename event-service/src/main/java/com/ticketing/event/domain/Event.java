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
 *   <li><b>Sahiplik (ADR-0014):</b> Etkinliği yalnızca sahibi ve yönetici yönetir (yayınla, ertele, iptal et).
 *   <li><b>Görünürlük:</b> Taslağı yalnızca sahibi ve yönetici görür; yayınlanmış ve iptal edilmiş etkinlik herkese
 *       açıktır.
 * </ul>
 *
 * <p>Rol ("organizatör mü?") uç noktada denetlenir ({@code @PreAuthorize}). Sahiplik ("bu etkinlik onun mu?") veriye
 * bağlı bir iş kuralıdır, bu yüzden burada: hangi adapter'dan gelinirse gelinsin (REST, ileride Kafka) atlanamaz.
 *
 * <p>GEÇİCİ: Kural ihlalleri şimdilik JDK exception'larıyla bildiriliyor ({@code IllegalArgumentException},
 * {@code IllegalStateException}, sahiplikte {@code SecurityException}). step-01.17'de kodlu ve i18n destekli
 * exception tiplerine geçilecek.
 */
public record Event(
        EventId id,
        OrganizerId organizerId,
        String name,
        String venue,
        Instant startsAt,
        int capacity,
        EventStatus status) {

    public Event {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(organizerId, "organizerId");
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
    public static Event draft(
            EventId id,
            OrganizerId organizerId,
            String name,
            String venue,
            Instant startsAt,
            int capacity,
            Instant now) {
        requireFuture(startsAt, now);
        return new Event(id, organizerId, name, venue, startsAt, capacity, EventStatus.DRAFT);
    }

    /** Bu kullanıcı etkinliği yönetebilir mi? Sahibi veya yönetici. */
    public boolean isManagedBy(Requester requester) {
        return requester.admin() || organizerId.value().equals(requester.userId());
    }

    /** Bu kullanıcı etkinliği görebilir mi? Taslak sadece yönetenlere görünür. */
    public boolean isVisibleTo(Requester requester) {
        return status != EventStatus.DRAFT || isManagedBy(requester);
    }

    // Sahiplik, durum kurallarından ÖNCE denetlenir: sahibi olmayan biri, hata mesajından etkinliğin durumunu
    // öğrenememeli ("zaten iptal edilmiş" yerine "senin değil").

    public Event publish(Requester requester) {
        requireManagedBy(requester);
        if (status != EventStatus.DRAFT) {
            throw new IllegalStateException("Sadece taslak etkinlik yayınlanabilir, durum: " + status);
        }
        return withStatus(EventStatus.PUBLISHED);
    }

    public Event reschedule(Instant newStartsAt, Instant now, Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        requireFuture(newStartsAt, now);
        return new Event(id, organizerId, name, venue, newStartsAt, capacity, status);
    }

    public Event cancel(Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        return withStatus(EventStatus.CANCELLED);
    }

    private Event withStatus(EventStatus newStatus) {
        return new Event(id, organizerId, name, venue, startsAt, capacity, newStatus);
    }

    private void requireManagedBy(Requester requester) {
        if (!isManagedBy(requester)) {
            throw new SecurityException("Etkinliği sadece sahibi yönetebilir: " + id);
        }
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
