package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Bir koltuk tutma. Tutanın kimliği yazılmaz: istemci zaten kendisi. Tutmanın Redis'te mi tabloda mı olduğu da
 * yazılmaz: istemciyi ilgilendirmez.
 *
 * @param expiresAt bu andan sonra koltuklar kendiliğinden yeniden boşa çıkar
 */
record SeatHoldResponse(UUID id, UUID eventId, List<UUID> seatIds, Instant expiresAt) {

    static SeatHoldResponse from(SeatHold hold) {
        return new SeatHoldResponse(
                hold.id().value(),
                hold.eventId().value(),
                hold.seats().stream().map(SeatId::value).toList(),
                hold.expiresAt());
    }
}
