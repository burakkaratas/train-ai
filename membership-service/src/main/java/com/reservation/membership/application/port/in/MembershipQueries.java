package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.Requester;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Giriş portu: müşterinin kendi üyelikleri; sağlayıcının planlarının üyeleri. */
public interface MembershipQueries {

    /** Yoksa ya da başkasınınsa 404 ({@code MBR-BUS-0007}). */
    Membership get(MembershipId id, UUID customerId);

    /** Müşterinin üyelikleri, kapanmışlar dahil, yeniden eskiye; {@code before} önceki sayfanın {@code next}'i. */
    MembershipPage list(UUID customerId, @Nullable MembershipId before, int limit);

    /**
     * Planın üyeleri, ayrılanlar dahil, yeniden eskiye. Planın sahibi ya da yönetici; başkasının planı 404
     * ({@code MBR-BUS-0001}). İlk ücreti alınmamış üyelik listede yok.
     */
    MembershipPage members(PlanId planId, @Nullable MembershipId before, int limit, Requester requester);

    record MembershipPage(List<Membership> items, @Nullable MembershipId next) {}
}
