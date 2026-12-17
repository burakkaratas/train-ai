package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.EventQueries.SectionSeats;
import com.reservation.inventory.domain.SeatStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** Bir bölümün fiyatı ve koltukları. Fiyat bölümün tüm koltuklarında aynı: her koltukta tekrar edilmez. */
record SectionSeatsResponse(String section, PriceResponse price, List<SeatResponse> seats) {

    static SectionSeatsResponse from(SectionSeats found) {
        return new SectionSeatsResponse(
                found.section().value(),
                PriceResponse.from(found.price()),
                found.seats().stream()
                        .map(seat -> new SeatResponse(seat.id().value(), seat.row(), seat.number(), seat.status()))
                        .toList());
    }

    /** Bir koltuk. Tutulmuş koltuk {@code HELD}; kimin tuttuğu yazılmaz (ADR-0032). */
    record SeatResponse(
            UUID id,
            @Schema(example = "12") String row,
            @Schema(example = "7") int number,
            SeatStatus status) {}
}
