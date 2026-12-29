package com.reservation.membership.application.service;

import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanTerms;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** Planın denetim kaydındaki hâli (ADR-0088): yürürlükteki sürümün numarası ve koşulları, kapalı mı. */
record PlanAudit(
        String name,
        int number,
        BigDecimal price,
        String currency,
        int periodMonths,
        int discountPercent,
        int earlyAccessHours,
        @Nullable Integer maxOpenHolds,
        boolean closed) {

    static PlanAudit of(Plan plan) {
        PlanTerms terms = plan.current().terms();
        return new PlanAudit(
                plan.name(),
                plan.current().number(),
                terms.price().amount(),
                terms.price().currency().getCurrencyCode(),
                terms.periodMonths(),
                terms.discountPercent(),
                terms.earlyAccessHours(),
                terms.maxOpenHolds(),
                plan.isClosed());
    }
}
