package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.QuantityHold;
import java.time.Instant;
import java.util.UUID;

/**
 * Bir adet tutması. Tutanın kimliği ve tutmanın Redis'te mi tabloda mı olduğu yazılmaz (slot tutmasıyla aynı).
 *
 * @param expiresAt bu andan sonra yerler kendiliğinden havuza döner
 */
record QuantityHoldResponse(UUID id, UUID eventId, String section, int quantity, Instant expiresAt) {

    static QuantityHoldResponse from(QuantityHold hold) {
        return new QuantityHoldResponse(
                hold.id().value(), hold.eventId().value(), hold.section().value(), hold.quantity(), hold.expiresAt());
    }
}
