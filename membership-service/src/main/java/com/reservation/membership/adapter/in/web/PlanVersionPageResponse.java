package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.PlanQueries.VersionPage;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Bir sayfa sürüm; {@code next} sonraki sayfanın {@code after} değeri (sürüm numarası), son sayfada yok. */
record PlanVersionPageResponse(
        List<PlanVersionResponse> items, @Nullable Integer next) {

    static PlanVersionPageResponse from(VersionPage page) {
        return new PlanVersionPageResponse(
                page.items().stream().map(PlanVersionResponse::from).toList(), page.next());
    }
}
