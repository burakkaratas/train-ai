package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.EventOccupancy;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Bir etkinliğin bölüm başına doluluğu. */
record EventOccupancyResponse(
        UUID eventId,
        UUID resourceId,
        Instant startsAt,
        List<Section> sections,

        @Schema(description = "Görünümün son yenilemesinin gördüğü en yeni satış ve katalog olayının eskisi") @Nullable
        Instant asOf) {

    static EventOccupancyResponse from(EventOccupancy occupancy) {
        return new EventOccupancyResponse(
                occupancy.eventId(),
                occupancy.resourceId(),
                occupancy.startsAt(),
                occupancy.sections().stream().map(Section::from).toList(),
                occupancy.asOf());
    }

    @Schema(name = "OccupancySection")
    record Section(
            String section,

            @Schema(description = "Numaralı (slot) bölüm mü, adetli mi")
            boolean numbered,

            long capacity,
            long sold,

            @Schema(description = "sold / capacity, 0 ile 1 arası")
            double ratio) {

        static Section from(EventOccupancy.Section section) {
            return new Section(
                    section.section(), section.numbered(), section.capacity(), section.sold(), section.ratio());
        }
    }
}
