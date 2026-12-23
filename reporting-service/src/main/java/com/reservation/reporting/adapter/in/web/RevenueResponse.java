package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.RevenueReport;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Günlük net gelir; gün ve para birimi başına bir satır, ödeme olmayan gün yazılmaz. */
record RevenueResponse(
        List<Day> days,

        @Schema(description = "Görünümün son yenilemesinin gördüğü en yeni ödeme; henüz yenilenmediyse null") @Nullable
        Instant asOf) {

    static RevenueResponse from(RevenueReport report) {
        return new RevenueResponse(report.days().stream().map(Day::from).toList(), report.asOf());
    }

    @Schema(name = "RevenueDay")
    record Day(
            LocalDate day,
            String currency,

            @Schema(description = "Alınan eksi iade edilen") BigDecimal net,

            @Schema(description = "Alınan ödeme sayısı") long captured,

            @Schema(description = "İade sayısı") long refunded) {

        static Day from(RevenueReport.Day day) {
            return new Day(day.day(), day.currency(), day.net(), day.captured(), day.refunded());
        }
    }
}
