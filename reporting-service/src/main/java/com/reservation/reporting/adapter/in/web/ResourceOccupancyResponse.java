package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.ResourceOccupancy;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Kiralanan bir kaynağın dönemdeki doluluğu. */
record ResourceOccupancyResponse(
        UUID resourceId,
        Instant from,
        Instant to,

        @Schema(description = "Satılan aralıkların döneme düşen dakikaları")
        long bookedMinutes,

        @Schema(description = "Dönemin bütün dakikaları") long totalMinutes,

        @Schema(description = "bookedMinutes / totalMinutes")
        double ratio,

        @Schema(description = "Okuma modeline yazılmış en yeni satış; yoksa null") @Nullable
        Instant asOf) {

    static ResourceOccupancyResponse from(ResourceOccupancy occupancy) {
        return new ResourceOccupancyResponse(
                occupancy.resourceId(),
                occupancy.period().from(),
                occupancy.period().to(),
                occupancy.bookedMinutes(),
                occupancy.totalMinutes(),
                occupancy.ratio(),
                occupancy.asOf());
    }
}
