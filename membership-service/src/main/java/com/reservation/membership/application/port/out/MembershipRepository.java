package com.reservation.membership.application.port.out;

import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.PlanId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Çıkış portu: üyeliklerin deposu. */
public interface MembershipRepository {

    /** Yeni üyeliği yazar; müşterinin bu sağlayıcıda açık bir üyeliği varsa yazmaz, {@code false} döner. */
    boolean add(Membership membership);

    /** Üyeliğin yeni hâli. {@link #findForUpdate} ile kilitlenmiş olmalı. */
    void update(Membership membership);

    Optional<Membership> findById(MembershipId id);

    /** Üyeliği işlem bitene kadar kilitler: müşteri, payment'ın sonucu ve zamanlanmış iş sırayla işlenir. */
    Optional<Membership> findForUpdate(MembershipId id);

    /** Müşterinin üyelikleri, kimliğe göre azalan. */
    List<Membership> findByCustomer(UUID customerId, @Nullable MembershipId before, int limit);

    /** Planın başlamış üyelikleri, kapanmışlar dahil, kimliğe göre azalan. */
    List<Membership> findByPlan(PlanId planId, @Nullable MembershipId before, int limit);

    /** Müşterinin açık üyelikleri ({@code MembershipStatus#isOpen}). */
    List<MembershipId> findOpen(UUID customerId);

    /** {@link Membership#dueAt} anı gelmiş üyelikler, en eskisi önce. */
    List<MembershipId> findDue(Instant now, int limit);
}
