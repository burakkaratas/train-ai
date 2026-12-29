package com.reservation.membership.adapter.in.web;

import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Müşterinin üyeliği ve girdiği plan sürümünün koşulları. */
record MembershipResponse(
        UUID id,
        UUID planId,
        UUID providerId,

        @Schema(description = "Üyenin girdiği sürüm; plan değişse de dönem sonuna kadar bu")
        PlanVersionResponse plan,

        MembershipStatus status,

        @Schema(description = "Ücretin sonucu bekleniyor") boolean paymentInProgress,

        @Schema(description = "Son ödeme alınamadıysa nedeni", example = "INSUFFICIENT_FUNDS") @Nullable
        String paymentFailure,

        @Schema(description = "İlk ücretin alınması gereken son an")
        Instant payBy,

        @Schema(description = "Üyeliğin başladığı an; ücret alınana kadar yok") @Nullable
        Instant startedAt,

        @Schema(description = "Dönemin sonu (hariç); avantajlar buraya kadar") @Nullable
        Instant validUntil,

        @Schema(description = "İptalin istendiği an; ACTIVE üyelik validUntil'a kadar sürer") @Nullable
        Instant cancelRequestedAt,

        Instant createdAt) {

    static MembershipResponse from(Membership membership) {
        return new MembershipResponse(
                membership.id().value(),
                membership.planId().value(),
                membership.providerId().value(),
                PlanVersionResponse.from(membership.version()),
                membership.status(),
                membership.payment().inProgress(),
                membership.payment().failure(),
                membership.payBy(),
                membership.startedAt(),
                membership.validUntil(),
                membership.cancelRequestedAt(),
                membership.createdAt());
    }
}
