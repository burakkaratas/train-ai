package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.Funnel;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Durum başına o duruma geçen rezervasyonlar; her durum yazılır, geçen yoksa 0. */
record FunnelResponse(
        List<Step> steps,

        @Schema(description = "Okuma modeline yazılmış en yeni rezervasyon olayı; yoksa null") @Nullable
        Instant asOf) {

    static FunnelResponse from(Funnel funnel) {
        return new FunnelResponse(
                Arrays.stream(BookingStatus.values())
                        .map(status -> new Step(status, funnel.count(status)))
                        .toList(),
                funnel.asOf());
    }

    @Schema(name = "FunnelStep")
    record Step(BookingStatus status, long bookings) {}
}
