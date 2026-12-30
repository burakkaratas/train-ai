package com.reservation.backoffice.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Planın sahibindeki hâli ve en yeni üyeleri. Üyenin kim olduğu yok: API de yazmaz (ADR-0107). */
public record PlanDetail(
        UUID id, UUID providerId, String name, @Nullable Instant closedAt, List<Member> members) {

    public record Member(
            UUID id,
            String status,
            int planVersion,
            @Nullable Instant startedAt,
            @Nullable Instant validUntil,
            boolean cancelRequested) {}
}
