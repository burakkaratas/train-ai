package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SlotId;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * Slot tutma isteği. Slot sayısı (1-10) ve tekrar kuralı domain'de ({@code SlotHold}); burada yalnızca biçim.
 *
 * @param slotIds aynı etkinliğin slotları; bölümleri farklı olabilir
 */
record HoldSlotsRequest(
        @ArraySchema(
                arraySchema = @Schema(description = "Tutulacak slotlar, en çok 10"),
                schema = @Schema(example = "01a281be-9e03-74ce-a504-c85c6d13e979"))
        @NotNull
        List<@NotNull UUID> slotIds) {

    List<SlotId> slots() {
        return slotIds.stream().map(SlotId::new).toList();
    }
}
