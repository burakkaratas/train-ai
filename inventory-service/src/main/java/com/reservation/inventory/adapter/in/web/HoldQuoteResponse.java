package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.HoldQuote;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * Bir tutmanın teklifi (ADR-0046): booking-service rezervasyonu bununla açar. Üç ayırma türünde aynı biçim.
 *
 * @param price satışta yazılacak fiyat: slotların bölüm fiyatları toplamı, bölüm fiyatı × adet ya da aralığın fiyatı
 * @param expiresAt bu andan sonra tutma düşer
 */
record HoldQuoteResponse(
        UUID holdId,
        UUID holderId,

        @Schema(
                description = "Satan sağlayıcı (ADR-0057): slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın"
                        + " sahibi. booking rezervasyona, payment ödemeye yazar.")
        UUID providerId,

        PriceResponse price,
        Instant expiresAt) {

    static HoldQuoteResponse from(HoldQuote quote) {
        return new HoldQuoteResponse(
                quote.holdId().value(),
                quote.holderId(),
                quote.providerId().value(),
                PriceResponse.from(quote.price()),
                quote.expiresAt());
    }
}
