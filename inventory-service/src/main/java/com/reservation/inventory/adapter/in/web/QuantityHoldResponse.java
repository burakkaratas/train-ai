package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.QuantityHold;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir adet tutması. Tutanın kimliği ve tutmanın Redis'te mi tabloda mı olduğu yazılmaz (slot tutmasıyla aynı).
 *
 * @param expiresAt bu andan sonra yerler kendiliğinden havuza döner
 */
record QuantityHoldResponse(
        UUID id,
        UUID eventId,
        String section,
        int quantity,
        Instant expiresAt,

        @Schema(description = "Ödenecek tutar, üyelik indirimiyle; tutma boyunca değişmez (ADR-0105).") @Nullable
        PriceResponse price) {

    static QuantityHoldResponse from(QuantityHold hold) {
        return new QuantityHoldResponse(
                hold.id().value(),
                hold.eventId().value(),
                hold.section().value(),
                hold.quantity(),
                hold.expiresAt(),
                hold.price() == null ? null : PriceResponse.from(hold.price()));
    }
}
