package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.MembershipQueries.MembershipPage;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Planın bir sayfa üyesi; {@code next} sonraki sayfanın {@code after} değeri, son sayfada yok. */
record MemberPageResponse(List<Member> items, @Nullable UUID next) {

    static MemberPageResponse from(MembershipPage page) {
        MembershipId next = page.next();
        return new MemberPageResponse(
                page.items().stream().map(Member::from).toList(), next == null ? null : next.value());
    }

    /**
     * Sağlayıcının gördüğü üye (ADR-0107). Kim olduğu yazılmaz: ne müşteri kimliği, ne ad, ne e-posta. Sağlayıcı üyeyi
     * üyelik numarasıyla tanır; numara müşterinin ekranında da var.
     */
    @Schema(name = "Member")
    record Member(
            @Schema(description = "Üyelik numarası; müşteri de kendi ekranında görür")
            UUID id,

            MembershipStatus status,

            @Schema(description = "Üyenin içinde bulunduğu plan sürümü")
            int planVersion,

            @Schema(description = "Üyeliğin başladığı an") @Nullable
            Instant startedAt,

            @Schema(description = "Dönemin sonu (hariç)") @Nullable
            Instant validUntil,

            @Schema(description = "Müşteri iptal istedi: dönem sonunda ayrılır, yenilenmez")
            boolean cancelRequested) {

        static Member from(Membership membership) {
            return new Member(
                    membership.id().value(),
                    membership.status(),
                    membership.version().number(),
                    membership.startedAt(),
                    membership.validUntil(),
                    membership.cancelRequestedAt() != null);
        }
    }
}
