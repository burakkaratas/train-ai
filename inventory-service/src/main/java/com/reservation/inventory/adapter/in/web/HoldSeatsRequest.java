package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SeatId;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * Koltuk tutma isteği. Koltuk sayısı (1-10) ve tekrar kuralı domain'de ({@code SeatHold}); burada yalnızca biçim.
 *
 * @param seatIds aynı etkinliğin koltukları; bölümleri farklı olabilir
 */
record HoldSeatsRequest(
        @ArraySchema(
                arraySchema = @Schema(description = "Tutulacak koltuklar, en çok 10"),
                schema = @Schema(example = "01a281be-9e03-74ce-a504-c85c6d13e979"))
        @NotNull
        List<@NotNull UUID> seatIds) {

    List<SeatId> seats() {
        return seatIds.stream().map(SeatId::new).toList();
    }
}
