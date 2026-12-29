package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.MembershipQueries.MembershipPage;
import com.reservation.membership.domain.MembershipId;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Bir sayfa üyelik; {@code next} sonraki sayfanın {@code after} değeri, son sayfada yok. */
record MembershipPageResponse(
        List<MembershipResponse> items, @Nullable UUID next) {

    static MembershipPageResponse from(MembershipPage page) {
        MembershipId next = page.next();
        return new MembershipPageResponse(
                page.items().stream().map(MembershipResponse::from).toList(), next == null ? null : next.value());
    }
}
