package com.reservation.backoffice.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Üye sayıları (ADR-0107): bütün sağlayıcılar, toplam ve plan başına; {@code asOf} {@link Revenue}'deki gibi. */
public record MembershipSummary(
        Members total, List<PlanMembers> plans, @Nullable Instant asOf) {

    /** Bir planın sayıları; adı okuma modelinde yok, plan seçilince membership-service'ten okunur. */
    public record PlanMembers(UUID planId, Members members) {}

    /**
     * Şimdiki üyeler ve aralıkta katılan, ayrılan.
     *
     * @param churn aralığın başındaki üyelerden ayrılanların payı (0-1); başta üye yoksa yok
     */
    public record Members(
            long current,
            long pastDue,
            long leaving,
            long joined,
            long left,
            @Nullable Double churn) {}
}
