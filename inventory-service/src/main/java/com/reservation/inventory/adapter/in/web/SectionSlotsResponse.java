package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.EventQueries.SectionSlots;
import com.reservation.inventory.domain.SlotStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** Bir bölümün fiyatı ve slotları. Fiyat bölümün tüm slotlarında aynı: her slotta tekrar edilmez. */
record SectionSlotsResponse(String section, PriceResponse price, List<SlotResponse> slots) {

    static SectionSlotsResponse from(SectionSlots found) {
        return new SectionSlotsResponse(
                found.section().value(),
                PriceResponse.from(found.price()),
                found.slots().stream()
                        .map(slot -> new SlotResponse(slot.id().value(), slot.row(), slot.number(), slot.status()))
                        .toList());
    }

    /** Bir slot. Tutulmuş slot {@code HELD}; kimin tuttuğu yazılmaz (ADR-0032). */
    record SlotResponse(
            UUID id,
            @Schema(example = "12") String row,
            @Schema(example = "7") int number,
            SlotStatus status) {}
}
