package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.RangeHold;
import java.time.Instant;
import java.util.UUID;

/**
 * Bir aralık tutması (ADR-0037). Tutanın kimliği yazılmaz: istemci zaten kendisi.
 *
 * @param price süre × kaynağın saatlik ücreti; satış (step-05) bu fiyatla yapılır
 * @param expiresAt bu andan sonra aralık kendiliğinden yeniden boşa çıkar
 */
record RangeHoldResponse(UUID id, UUID resourceId, Instant from, Instant to, PriceResponse price, Instant expiresAt) {

    static RangeHoldResponse from(RangeHold hold) {
        return new RangeHoldResponse(
                hold.id().value(),
                hold.resourceId().value(),
                hold.range().start(),
                hold.range().end(),
                PriceResponse.from(hold.price()),
                hold.expiresAt());
    }
}
