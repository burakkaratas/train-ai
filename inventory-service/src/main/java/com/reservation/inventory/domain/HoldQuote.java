package com.reservation.inventory.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Bir tutmanın teklifi (ADR-0046): booking-service rezervasyonu açarken tutmanın kimin olduğunu, fiyatını ve ne zaman
 * düşeceğini sorar. Fiyat satıştakiyle aynı hesap ({@link SlotSale#priceOf}, {@link QuantitySale#priceOf},
 * {@link RangeHold#price()}); satış yine onay anında kendi fiyatını yazar.
 *
 * @param holderId tutmayı yapan kullanıcı
 * @param providerId satan sağlayıcı (ADR-0057): slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın sahibi.
 *     booking rezervasyona, payment ödemeye yazar; raporlamanın kapsamı ({@code provider_id = sub}) servisler arası
 *     birleştirme olmadan kurulur
 * @param expiresAt bu andan sonra tutma düşer; rezervasyon da ödemeyi bu ana kadar bekler
 * @param items tutmanın içeriği (ADR-0099): yerler, adet ya da aralık; rezervasyonda gösterilir
 */
public record HoldQuote(
        HoldId holdId, UUID holderId, ProviderId providerId, Money price, Instant expiresAt, HeldItems items) {

    public HoldQuote {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(items, "items");
    }
}
