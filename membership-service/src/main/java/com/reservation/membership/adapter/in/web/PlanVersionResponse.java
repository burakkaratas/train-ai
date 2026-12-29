package com.reservation.membership.adapter.in.web;

import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.PlanVersion;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Yayınlanmış bir sürüm; değişmez. {@code maxOpenHolds} yoksa sistemin taban sınırı geçerli. */
record PlanVersionResponse(
        int number,
        BigDecimal amount,
        String currency,
        int periodMonths,
        int discountPercent,
        int earlyAccessHours,
        @Nullable Integer maxOpenHolds,
        Instant publishedAt) {

    static PlanVersionResponse from(PlanVersion version) {
        PlanTerms terms = version.terms();
        return new PlanVersionResponse(
                version.number(),
                terms.price().amount(),
                terms.price().currency().getCurrencyCode(),
                terms.periodMonths(),
                terms.discountPercent(),
                terms.earlyAccessHours(),
                terms.maxOpenHolds(),
                version.publishedAt());
    }
}
