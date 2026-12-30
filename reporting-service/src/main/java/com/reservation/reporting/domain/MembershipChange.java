package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Üyeliğin yeni hâli, olaydan (ADR-0107): {@code membership_current}'ın satırı. Üyenin kimliği yok: rapor sayıları gösterir.
 *
 * @param startedAt ilk ücretin alındığı an
 * @param cancelRequested müşteri iptal istedi, dönem sonunda ayrılacak
 * @param occurredAt üyeliğin değiştiği an
 * @param version üyeliğin sürümü: en yükseği son durum
 * @param messageId olayın kimliği; yalnızca iz için
 */
public record MembershipChange(
        UUID membershipId,
        UUID providerId,
        UUID planId,
        MembershipState state,
        Instant startedAt,
        boolean cancelRequested,
        Instant occurredAt,
        long version,
        UUID messageId) {

    public MembershipChange {
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(planId, "planId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(messageId, "messageId");
    }

    /** Ayrıldığı an: kapanmış üyelik bir daha değişmez, son olayının anı kapandığı andır. */
    public @Nullable Instant endedAt() {
        return state.isEnded() ? occurredAt : null;
    }
}
