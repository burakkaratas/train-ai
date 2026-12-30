package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.MembershipRevenue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Günlük plan geliri; gün ve para birimi başına bir satır, ücret alınmayan gün yazılmaz. */
record MembershipRevenueResponse(
        List<MembershipRevenueDay> days,

        @Schema(description = "Okuma modeline yazılmış en yeni üyelik ücreti; yoksa null") @Nullable
        Instant asOf) {

    static MembershipRevenueResponse from(MembershipRevenue revenue) {
        return new MembershipRevenueResponse(
                revenue.days().stream()
                        .map(day -> new MembershipRevenueDay(day.day(), day.currency(), day.amount(), day.payments()))
                        .toList(),
                revenue.asOf());
    }

    record MembershipRevenueDay(
            LocalDate day,
            String currency,

            @Schema(description = "Alınan üyelik ücretleri") BigDecimal amount,

            @Schema(description = "Alınan ücret sayısı") long payments) {}
}
