package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.PlanQueries.PlanPage;
import com.reservation.membership.domain.PlanId;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Bir sayfa plan; {@code next} sonraki sayfanın {@code after} değeri, son sayfada yok. */
record PlanPageResponse(List<PlanResponse> items, @Nullable UUID next) {

    static PlanPageResponse from(PlanPage page) {
        PlanId next = page.next();
        return new PlanPageResponse(
                page.items().stream().map(PlanResponse::from).toList(), next == null ? null : next.value());
    }
}
