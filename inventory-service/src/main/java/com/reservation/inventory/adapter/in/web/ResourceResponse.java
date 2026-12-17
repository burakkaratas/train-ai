package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Resource;
import java.util.List;
import java.util.UUID;

/**
 * Kaynağın API görünümü: oturma planı. {@code seats} toplam koltuk, yani kaynakta açılan etkinliğin kapasitesi.
 * {@code turnoverMinutes}: etkinlikten sonraki hazırlık süresi (ADR-0036).
 */
record ResourceResponse(
        UUID id, UUID ownerId, String name, int seats, long turnoverMinutes, List<SectionResponse> sections) {

    static ResourceResponse from(Resource resource) {
        return new ResourceResponse(
                resource.id().value(),
                resource.ownerId().value(),
                resource.name(),
                resource.seatCount(),
                resource.turnover().toMinutes(),
                resource.sections().stream()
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
