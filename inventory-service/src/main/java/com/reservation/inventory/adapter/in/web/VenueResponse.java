package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Venue;
import java.util.List;
import java.util.UUID;

/** Salonun API görünümü: oturma planı. {@code seats} toplam koltuk, yani salonda açılan etkinliğin kapasitesi. */
record VenueResponse(UUID id, UUID ownerId, String name, int seats, List<SectionResponse> sections) {

    static VenueResponse from(Venue venue) {
        return new VenueResponse(
                venue.id().value(),
                venue.ownerId().value(),
                venue.name(),
                venue.seatCount(),
                venue.sections().stream()
                        .map(section -> new SectionResponse(
                                section.code().value(),
                                section.seatCount(),
                                section.rows().stream()
                                        .map(row -> new RowResponse(row.label(), row.seats()))
                                        .toList()))
                        .toList());
    }

    record SectionResponse(String code, int seats, List<RowResponse> rows) {}

    record RowResponse(String label, int seats) {}
}
