package com.reservation.inventory.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Etkinlik (aggregate root). Değişmez (immutable): her komut, değişmiş yeni bir {@code Event} döner.
 *
 * <p>İş kuralları burada, düz Java ile yazılır; Spring veya veritabanı bilmez (ADR-0010). Kurallar:
 *
 * <ul>
 *   <li>Ad boş olamaz.
 *   <li><b>Kaynak ve fiyat (ADR-0031):</b> etkinlik bir kaynakta açılır; kaynağın her bölümüne bir fiyat verilir, kaynakta
 *       olmayan bölüme verilmez. Fiyatların hepsi aynı para biriminde. Sağlayıcı yalnızca kendi kaynağını kullanır.
 *       Kapasite saklanmaz: kaynağın slot sayısıdır.
 *   <li>Başlangıç zamanı gelecekte olmalıdır (oluşturma ve erteleme). Bitiş başlangıçtan sonradır; erteleme süreyi korur,
 *       bitiş de aynı kadar kayar.
 *   <li><b>Kaynakta çakışma yok (ADR-0036):</b> yayınlanmış etkinlik kaynağı {@link #occupancyOn} aralığı için kaplar;
 *       aynı kaynakta kesişen ikinci etkinlik yayınlanamaz ya da oraya ertelenemez. Kural birden çok etkinliğe bakar,
 *       bu yüzden aggregate'ın değil veritabanının kısıtıdır (use case çağırır).
 *   <li>Sadece taslak (DRAFT) etkinlik yayınlanır.
 *   <li>İptal edilmiş etkinlik değiştirilemez.
 *   <li><b>Sahiplik (ADR-0014):</b> Etkinliği yalnızca sahibi ve yönetici yönetir (yayınla, ertele, iptal et).
 *   <li><b>Görünürlük:</b> Taslağı yalnızca sahibi ve yönetici görür; yayınlanmış ve iptal edilmiş etkinlik herkese
 *       açıktır.
 * </ul>
 *
 * <p>Rol ("sağlayıcı mı?") uç noktada denetlenir ({@code @PreAuthorize}). Sahiplik ("bu etkinlik onun mu?") veriye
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
        ResourceId resourceId,
        Instant startsAt,
        Instant endsAt,
        Map<SectionCode, Money> prices,
        EventStatus status,
        long version,
        @Nullable Instant saleOpensAt) {

    /** Genel satış başlangıcı olmayan etkinlik: yayınlanınca herkese açık. */
    public Event(
            EventId id,
            ProviderId providerId,
            String name,
            ResourceId resourceId,
            Instant startsAt,
            Instant endsAt,
            Map<SectionCode, Money> prices,
            EventStatus status,
            long version) {
        this(id, providerId, name, resourceId, startsAt, endsAt, prices, status, version, null);
    }

    public Event {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(endsAt, "endsAt");
        Objects.requireNonNull(resourceId, "resourceId");
        Objects.requireNonNull(status, "status");
        prices = Map.copyOf(prices);
        if (name.isBlank()) {
            throw new ValidationException("INV-VAL-0001");
        }
        if (!endsAt.isAfter(startsAt)) {
            throw new ValidationException("INV-VAL-0024", startsAt, endsAt);
        }
        if (prices.values().stream().map(Money::currency).distinct().count() > 1) {
            throw new ValidationException("INV-VAL-0015");
        }
    }

    /**
     * Yeni bir taslak etkinlik; sahibi isteği yapan kullanıcı. {@code now}, saat dışarıdan verilir: test edilebilirlik
     * için {@code Clock} kullanılmaz.
     *
     * <p>Sıra: önce kaynağın sahipliği (403), sonra fiyatlar ve zaman (400). Başkasının kaynağını kullanmaya çalışan,
     * hata mesajından kaynağın bölümlerini öğrenmesin.
     */
    public static Event draft(
            EventId id,
            Requester requester,
            String name,
            Resource resource,
            Instant startsAt,
            Instant endsAt,
            List<SectionPrice> prices,
            Instant now) {
        resource.requireUsableBy(requester);
        resource.requireSlots();
        Map<SectionCode, Money> bySection = new HashMap<>();
        for (SectionPrice price : prices) {
            if (!resource.sectionCodes().contains(price.section())) {
                throw new ValidationException("INV-VAL-0013", price.section());
            }
            if (bySection.put(price.section(), price.price()) != null) {
                throw new ValidationException("INV-VAL-0018", price.section());
            }
        }
        for (SectionCode section : resource.sectionCodes()) {
            if (!bySection.containsKey(section)) {
                throw new ValidationException("INV-VAL-0012", section);
            }
        }
        requireFuture(startsAt, now);
        return new Event(
                id, requester.asProvider(), name, resource.id(), startsAt, endsAt, bySection, EventStatus.DRAFT, 0);
    }

    /** Etkinliğin kendisi: {@code [startsAt, endsAt)}. */
    public TimeRange schedule() {
        return new TimeRange(startsAt, endsAt);
    }

    /**
     * Etkinliğin kaynakta kapladığı aralık (ADR-0036): etkinlik ve ardından kaynağın hazırlık süresi. Aynı kaynakta iki
     * yayınlanmış etkinliğin bu aralıkları kesişmez; kuralı veritabanı korur ({@code resource_occupancy}).
     */
    public TimeRange occupancyOn(Resource resource) {
        return schedule().extendedBy(resource.turnover());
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
        if (saleOpensAt != null && !saleOpensAt.isBefore(newStartsAt)) {
            throw new ValidationException("INV-VAL-0035", saleOpensAt, newStartsAt);
        }
        Instant newEndsAt = newStartsAt.plus(schedule().duration());
        return new Event(
                id, providerId, name, resourceId, newStartsAt, newEndsAt, prices, status, version, saleOpensAt);
    }

    public Event cancel(Requester requester) {
        requireManagedBy(requester);
        requireNotCancelled();
        return withStatus(EventStatus.CANCELLED);
    }

    /**
     * Bu etkinlikte şimdi slot tutulabilir mi (ADR-0032)? Yalnızca yayınlanmış ve henüz başlamamış etkinlikte. Taslağın
     * slotu yok, iptal edilmişin satışı yok, başlamışın yeri kalmadı.
     */
    public void requireHoldable(Instant now) {
        if (status != EventStatus.PUBLISHED) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0009", status);
        }
        if (!startsAt.isAfter(now)) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0010");
        }
    }

    /**
     * Genel satış başladı mı, ya da üyenin erken erişimi onu açıyor mu (ADR-0105)? Başlangıç yoksa her zaman açık.
     * Yalnızca tutmada denetlenir: alınmış tutma satılır.
     */
    public void requireSaleOpenFor(MemberBenefits benefits, Instant now) {
        if (saleOpensAt != null && saleOpensAt.minus(benefits.earlyAccess()).isAfter(now)) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0024", saleOpensAt);
        }
    }

    /** Aynı taslak, genel satış başlangıcıyla; satış etkinlik başlamadan açılmalı. */
    public Event openingSaleAt(@Nullable Instant opensAt) {
        if (opensAt != null && !opensAt.isBefore(startsAt)) {
            throw new ValidationException("INV-VAL-0035", opensAt, startsAt);
        }
        return new Event(id, providerId, name, resourceId, startsAt, endsAt, prices, status, version, opensAt);
    }

    /**
     * Bu etkinliğin bir tutması şimdi satılabilir mi (ADR-0042)? Yalnızca yayınlanmış etkinlikte. İptal edilen
     * etkinliğin tutması satılmaz ({@code INV-BUS-0019}). Başlamış olması engel değil: tutma başlamadan alındı, ödeme
     * birkaç dakika sürebilir.
     */
    public void requireSellable() {
        if (status != EventStatus.PUBLISHED) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0019", status);
        }
    }

    /** Bölümün fiyatı. Bölüm etkinlikte yoksa {@code INV-VAL-0013} (tutma bunu önceden denetler). */
    public Money priceOf(SectionCode section) {
        Money price = prices.get(section);
        if (price == null) {
            throw new ValidationException("INV-VAL-0013", section);
        }
        return price;
    }

    private Event withStatus(EventStatus newStatus) {
        return new Event(id, providerId, name, resourceId, startsAt, endsAt, prices, newStatus, version, saleOpensAt);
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
