package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Giriş portu: müşterinin kendi üyelikleri. */
public interface MembershipQueries {

    /** Yoksa ya da başkasınınsa 404 ({@code MBR-BUS-0007}). */
    Membership get(MembershipId id, UUID customerId);

    /** Müşterinin üyelikleri, kapanmışlar dahil, yeniden eskiye; {@code before} önceki sayfanın {@code next}'i. */
    MembershipPage list(UUID customerId, @Nullable MembershipId before, int limit);

    record MembershipPage(List<Membership> items, @Nullable MembershipId next) {}
}
