package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.HoldQuote;
import java.time.Instant;
import java.util.UUID;

/**
 * Bir tutmanın teklifi (ADR-0046): booking-service rezervasyonu bununla açar. Üç ayırma türünde aynı biçim.
 *
 * @param price satışta yazılacak fiyat: slotların bölüm fiyatları toplamı, bölüm fiyatı × adet ya da aralığın fiyatı
 * @param expiresAt bu andan sonra tutma düşer
 */
record HoldQuoteResponse(UUID holdId, UUID holderId, PriceResponse price, Instant expiresAt) {

    static HoldQuoteResponse from(HoldQuote quote) {
        return new HoldQuoteResponse(
                quote.holdId().value(), quote.holderId(), PriceResponse.from(quote.price()), quote.expiresAt());
    }
}
