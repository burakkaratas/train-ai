package com.reservation.membership.adapter.in.web;

import com.reservation.membership.domain.Plan;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Plan ve yürürlükteki sürümü. {@code closedAt} yalnızca kapatılmış planda. */
record PlanResponse(
        UUID id,
        UUID providerId,
        String name,
        PlanVersionResponse current,
        Instant createdAt,
        @Nullable Instant closedAt) {

    static PlanResponse from(Plan plan) {
        return new PlanResponse(
                plan.id().value(),
                plan.providerId().value(),
                plan.name(),
                PlanVersionResponse.from(plan.current()),
                plan.createdAt(),
                plan.closedAt());
    }
}
