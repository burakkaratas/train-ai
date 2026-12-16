package com.ticketing.event.domain;

import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.BusinessException.Reason;
import com.ticketing.platform.error.ValidationException;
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
 * <p><b>Hatalar (ADR-0016):</b> Kural ihlali kodlu bir exception'dır; mesaj event-service'in kataloğundadır
 * ({@code errors/messages.properties}). Değişmez bozulursa {@code ValidationException} (400). Durum uygun değilse
 * {@code BusinessException(CONFLICT)} (409). Sahibi değilse {@code BusinessException(ACCESS_DENIED)} (403).
 *
 * <p><b>Sürüm (ADR-0028):</b> {@code version}, saklanan hâlin kaç kez değiştiğidir. Domain onu artırmaz: komutlar
 * okudukları sürümü taşır, yeni sürümü depo yazar. İstemci onu {@code ETag} olarak görür; {@code If-Match} ile
 * gönderirse ve sürüm bu arada değiştiyse komut uygulanmaz (412).
 */
public record Event(
        EventId id,
        OrganizerId organizerId,
        String name,
        String venue,
        Instant startsAt,
        int capacity,
        EventStatus status,
        long version) {

    public Event {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(organizerId, "organizerId");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(status, "status");
        if (name.isBlank()) {
            throw new ValidationException("EVT-VAL-0001");
        }
        if (venue.isBlank()) {
            throw new ValidationException("EVT-VAL-0002");
        }
        if (capacity <= 0) {
            throw new ValidationException("EVT-VAL-0003", capacity);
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
        return new Event(id, organizerId, name, venue, startsAt, capacity, EventStatus.DRAFT, 0);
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
            throw new BusinessException(Reason.CONFLICT, "EVT-BUS-0002", status);
        }
        return withStatus(EventStatus.PUBLISHED);
    }

    public Event reschedule(Instant newStartsAt, Instant now, Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        requireFuture(newStartsAt, now);
        return new Event(id, organizerId, name, venue, newStartsAt, capacity, status, version);
    }

    public Event cancel(Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        return withStatus(EventStatus.CANCELLED);
    }

    private Event withStatus(EventStatus newStatus) {
        return new Event(id, organizerId, name, venue, startsAt, capacity, newStatus, version);
    }

    private void requireManagedBy(Requester requester) {
        if (!isManagedBy(requester)) {
            throw new BusinessException(Reason.ACCESS_DENIED, "EVT-BUS-0004", id.value());
        }
    }

    private void requireNotCancelled() {
        if (status == EventStatus.CANCELLED) {
            throw new BusinessException(Reason.CONFLICT, "EVT-BUS-0003");
        }
    }

    private static void requireFuture(Instant startsAt, Instant now) {
        if (!startsAt.isAfter(now)) {
            throw new ValidationException("EVT-VAL-0004", startsAt);
        }
    }
}
