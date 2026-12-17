package com.reservation.inventory.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Etkinlik (aggregate root). Değişmez (immutable): her komut, değişmiş yeni bir {@code Event} döner.
 *
 * <p>İş kuralları burada, düz Java ile yazılır; Spring veya veritabanı bilmez (ADR-0010). Kurallar:
 *
 * <ul>
 *   <li>Ad boş olamaz.
 *   <li><b>Salon ve fiyat (ADR-0031):</b> etkinlik bir salonda açılır; salonun her bölümüne bir fiyat verilir, salonda
 *       olmayan bölüme verilmez. Fiyatların hepsi aynı para biriminde. Sağlayıcı yalnızca kendi salonunu kullanır.
 *       Kapasite saklanmaz: salonun koltuk sayısıdır.
 *   <li>Başlangıç zamanı gelecekte olmalıdır (oluşturma ve erteleme).
 *   <li>Sadece taslak (DRAFT) etkinlik yayınlanır.
 *   <li>İptal edilmiş etkinlik değiştirilemez.
 *   <li><b>Sahiplik (ADR-0014):</b> Etkinliği yalnızca sahibi ve yönetici yönetir (yayınla, ertele, iptal et).
 *   <li><b>Görünürlük:</b> Taslağı yalnızca sahibi ve yönetici görür; yayınlanmış ve iptal edilmiş etkinlik herkese
 *       açıktır.
 * </ul>
 *
 * <p>Rol ("sağlayıcı mü?") uç noktada denetlenir ({@code @PreAuthorize}). Sahiplik ("bu etkinlik onun mu?") veriye
 * bağlı bir iş kuralıdır, bu yüzden burada: hangi adapter'dan gelinirse gelinsin (REST, ileride Kafka) atlanamaz.
 *
 * <p><b>Hatalar (ADR-0016):</b> Kural ihlali kodlu bir exception'dır; mesaj inventory-service'in kataloğundadır
 * ({@code errors/messages.properties}). Değişmez bozulursa {@code ValidationException} (400). Durum uygun değilse
 * {@code BusinessException(CONFLICT)} (409). Sahibi değilse {@code BusinessException(ACCESS_DENIED)} (403).
 *
 * <p><b>Sürüm (ADR-0028):</b> {@code version}, saklanan hâlin kaç kez değiştiğidir. Domain onu artırmaz: komutlar
 * okudukları sürümü taşır, yeni sürümü depo yazar. İstemci onu {@code ETag} olarak görür; {@code If-Match} ile
 * gönderirse ve sürüm bu arada değiştiyse komut uygulanmaz (412).
 */
public record Event(
        EventId id,
        ProviderId providerId,
        String name,
        VenueId venueId,
        Instant startsAt,
        Map<SectionCode, Money> prices,
        EventStatus status,
        long version) {

    public Event {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(venueId, "venueId");
        Objects.requireNonNull(status, "status");
        prices = Map.copyOf(prices);
        if (name.isBlank()) {
            throw new ValidationException("INV-VAL-0001");
        }
        if (prices.values().stream().map(Money::currency).distinct().count() > 1) {
            throw new ValidationException("INV-VAL-0015");
        }
    }

    /**
     * Yeni bir taslak etkinlik; sahibi isteği yapan kullanıcı. {@code now}, saat dışarıdan verilir: test edilebilirlik
     * için {@code Clock} kullanılmaz.
     *
     * <p>Sıra: önce salonun sahipliği (403), sonra fiyatlar ve zaman (400). Başkasının salonunu kullanmaya çalışan,
     * hata mesajından salonun bölümlerini öğrenmesin.
     */
    public static Event draft(
            EventId id,
            Requester requester,
            String name,
            Venue venue,
            Instant startsAt,
            List<SectionPrice> prices,
            Instant now) {
        venue.requireUsableBy(requester);
        Map<SectionCode, Money> bySection = new HashMap<>();
        for (SectionPrice price : prices) {
            if (!venue.sectionCodes().contains(price.section())) {
                throw new ValidationException("INV-VAL-0013", price.section());
            }
            if (bySection.put(price.section(), price.price()) != null) {
                throw new ValidationException("INV-VAL-0018", price.section());
            }
        }
        for (SectionCode section : venue.sectionCodes()) {
            if (!bySection.containsKey(section)) {
                throw new ValidationException("INV-VAL-0012", section);
            }
        }
        requireFuture(startsAt, now);
        return new Event(id, requester.asProvider(), name, venue.id(), startsAt, bySection, EventStatus.DRAFT, 0);
    }

    /** Bu kullanıcı etkinliği yönetebilir mi? Sahibi veya yönetici. */
    public boolean isManagedBy(Requester requester) {
        return requester.admin() || providerId.value().equals(requester.userId());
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
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0002", status);
        }
        return withStatus(EventStatus.PUBLISHED);
    }

    public Event reschedule(Instant newStartsAt, Instant now, Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        requireFuture(newStartsAt, now);
        return new Event(id, providerId, name, venueId, newStartsAt, prices, status, version);
    }

    public Event cancel(Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        return withStatus(EventStatus.CANCELLED);
    }

    /**
     * Bu etkinlikte şimdi koltuk tutulabilir mi (ADR-0032)? Yalnızca yayınlanmış ve henüz başlamamış etkinlikte. Taslağın
     * koltuğu yok, iptal edilmişin satışı yok, başlamışın yeri kalmadı.
     */
    public void requireHoldable(Instant now) {
        if (status != EventStatus.PUBLISHED) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0009", status);
        }
        if (!startsAt.isAfter(now)) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0010");
        }
    }

    private Event withStatus(EventStatus newStatus) {
        return new Event(id, providerId, name, venueId, startsAt, prices, newStatus, version);
    }

    private void requireManagedBy(Requester requester) {
        if (!isManagedBy(requester)) {
            throw new BusinessException(Reason.ACCESS_DENIED, "INV-BUS-0004", id.value());
        }
    }

    private void requireNotCancelled() {
        if (status == EventStatus.CANCELLED) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0003");
        }
    }

    private static void requireFuture(Instant startsAt, Instant now) {
        if (!startsAt.isAfter(now)) {
            throw new ValidationException("INV-VAL-0004", startsAt);
        }
    }
}
