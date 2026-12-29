package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir slot tutma. Tutanın kimliği yazılmaz: istemci zaten kendisi. Tutmanın Redis'te mi tabloda mı olduğu da
 * yazılmaz: istemciyi ilgilendirmez.
 *
 * @param expiresAt bu andan sonra slotlar kendiliğinden yeniden boşa çıkar
 */
record SlotHoldResponse(
        UUID id,
        UUID eventId,
        List<UUID> slotIds,
        Instant expiresAt,

        @Schema(description = "Ödenecek tutar, üyelik indirimiyle; tutma boyunca değişmez (ADR-0105).") @Nullable
        PriceResponse price) {

    static SlotHoldResponse from(SlotHold hold) {
        return new SlotHoldResponse(
                hold.id().value(),
                hold.eventId().value(),
                hold.slots().stream().map(SlotId::value).toList(),
                hold.expiresAt(),
                hold.price() == null ? null : PriceResponse.from(hold.price()));
    }
}
