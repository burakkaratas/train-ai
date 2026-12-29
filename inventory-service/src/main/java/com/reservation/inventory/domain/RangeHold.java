package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Bir kaynağın bir zaman aralığı için birkaç dakikalığına tutulması (ADR-0037): toplantı odası 14:00-16:00. Etkinlik
 * yok; müşteri kaynağın kendisini tutar. Slot tutması gibi geçici: süresi dolunca kendiliğinden kalkar, satış
 * (step-05) tutmayı kalıcı yapar.
 *
 * @param range kiralanan aralık; kaynağı kapladığı aralık buna kaynağın hazırlık süresi eklenerek bulunur
 * @param price tutma anındaki fiyat (kaynağın saatlik ücreti × süre); satış bu fiyatla yapılır
 * @param holderId tutan kullanıcı (token'daki {@code sub}); yalnızca o (ve yönetici) bırakabilir
 */
public record RangeHold(
        HoldId id, ResourceId resourceId, UUID holderId, TimeRange range, Money price, Instant expiresAt) {

    public RangeHold {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(resourceId, "resourceId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    /**
     * Yeni bir tutma. Sıra: kaynak kiralanıyor mu (409), aralık gelecekte mi (400), adıma ve süreye uyuyor mu (400).
     * Bitiş milisaniyeye kesilir (slot tutmasıyla aynı). Aralığın boş olup olmadığını veritabanı söyler.
     */
    public static RangeHold place(
            HoldId id,
            Resource resource,
            Requester requester,
            TimeRange range,
            MemberBenefits benefits,
            Instant now,
            Duration ttl) {
        RentalTerms terms = resource.requireRentable();
        if (!range.start().isAfter(now)) {
            throw new ValidationException("INV-VAL-0004", range.start());
        }
        terms.requireFits(range);
        terms.requireWithinHorizon(range, benefits, now);
        return new RangeHold(
                id,
                resource.id(),
                requester.userId(),
                range,
                terms.priceOf(range).discountedBy(benefits.discountPercent()),
                now.plus(ttl).truncatedTo(ChronoUnit.MILLIS));
    }

    /** Kaynağın kapladığı aralık: kiralama ve ardından hazırlık süresi (temizlik, oda düzeni). */
    public TimeRange occupancyOn(Resource resource) {
        return range.extendedBy(resource.turnover());
    }

    /** Bu kullanıcı tutmayı bırakabilir mi? Tutan ya da yönetici. */
    public boolean isReleasableBy(Requester requester) {
        return requester.admin() || holderId.equals(requester.userId());
    }
}
