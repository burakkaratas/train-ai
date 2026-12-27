package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldQuote;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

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
        Instant expiresAt,

        @Schema(description = "Tutulan yerler (ADR-0099): yalnızca slot tutmasında") @Nullable
        List<SlotPositionResponse> slots,

        @Schema(description = "Tutulan adet: yalnızca adet tutmasında", example = "3") @Nullable
        Integer quantity,

        @Schema(description = "Aralığın başı: yalnızca aralık tutmasında") @Nullable
        Instant from,

        @Schema(description = "Aralığın sonu (hariç): yalnızca aralık tutmasında") @Nullable
        Instant to) {

    /** Bir slotun kaynaktaki yeri. */
    record SlotPositionResponse(
            @Schema(example = "A") String section,
            @Schema(example = "1") String row,
            @Schema(example = "3") int number) {}

    static HoldQuoteResponse from(HoldQuote quote) {
        HeldItems items = quote.items();
        return new HoldQuoteResponse(
                quote.holdId().value(),
                quote.holderId(),
                quote.providerId().value(),
                PriceResponse.from(quote.price()),
                quote.expiresAt(),
                items instanceof HeldItems.Slots slots
                        ? slots.positions().stream()
                                .map(slot ->
                                        new SlotPositionResponse(slot.section().value(), slot.row(), slot.number()))
                                .toList()
                        : null,
                items instanceof HeldItems.Quantity quantity ? quantity.quantity() : null,
                items instanceof HeldItems.Range range ? range.range().start() : null,
                items instanceof HeldItems.Range range ? range.range().end() : null);
    }
}
