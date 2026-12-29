package com.reservation.membership.application.service;

import com.reservation.membership.application.port.in.PlanCommands;
import com.reservation.membership.application.port.in.PlanQueries;
import com.reservation.membership.application.port.out.PlanRepository;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.PlanVersion;
import com.reservation.membership.domain.ProviderId;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.audit.AuditTrail;
import com.reservation.platform.concurrency.ExpectedVersion;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Plan use case'leri (ADR-0103). */
@Service
@Transactional
class PlanService implements PlanCommands, PlanQueries {

    private final PlanRepository plans;
    private final Clock clock;

    PlanService(PlanRepository plans, Clock clock) {
        this.plans = plans;
        this.clock = clock;
    }

    @Override
    public Plan open(String name, PlanTerms terms, Requester requester) {
        Plan plan = Plan.open(PlanId.newId(clock.millis()), requester, name, terms, now());
        AuditTrail.target(plan.id().value());
        plans.add(plan);
        AuditTrail.changed(null, PlanAudit.of(plan));
        return plan;
    }

    @Override
    public Plan publish(PlanId id, PlanTerms terms, ExpectedVersion expected, Requester requester) {
        Plan current = managed(id, expected, requester);
        Plan published = current.publish(terms, requester, now());
        plans.addVersion(published);
        AuditTrail.changed(PlanAudit.of(current), PlanAudit.of(published));
        return published;
    }

    @Override
    public Plan close(PlanId id, ExpectedVersion expected, Requester requester) {
        Plan current = managed(id, expected, requester);
        Plan closed = current.close(requester, now());
        plans.update(closed);
        AuditTrail.changed(PlanAudit.of(current), PlanAudit.of(closed));
        return closed;
    }

    @Override
    @Transactional(readOnly = true)
    public Plan get(PlanId id) {
        return plans.findById(id).orElseThrow(() -> Plan.notFound(id));
    }

    @Override
    @Transactional(readOnly = true)
    public PlanPage list(@Nullable ProviderId provider, @Nullable PlanId after, int limit) {
        return planPage(plans.findOpenAfter(provider, after, limit + 1), limit);
    }

    @Override
    @Transactional(readOnly = true)
    public PlanPage listOwned(@Nullable PlanId before, int limit, Requester requester) {
        return planPage(plans.findOwnedBefore(requester.asProvider(), before, limit + 1), limit);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionPage versions(PlanId id, @Nullable Integer before, int limit) {
        get(id);
        List<PlanVersion> found = plans.findVersionsBefore(id, before, limit + 1);
        return new VersionPage(first(found, limit), next(found, limit, PlanVersion::number));
    }

    /**
     * Değiştirilecek plan, kilitli. Sahiplik sürümden önce denetlenir: başkasının planında 412, planın değiştiğini
     * söylerdi.
     */
    private Plan managed(PlanId id, ExpectedVersion expected, Requester requester) {
        AuditTrail.target(id.value());
        Plan plan = plans.findForUpdate(id)
                .filter(found -> found.isManagedBy(requester))
                .orElseThrow(() -> Plan.notFound(id));
        expected.check(plan.revision());
        return plan;
    }

    /** Veritabanının duyarlığı (mikrosaniye): yanıttaki an, sonradan okunanla aynı olsun. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static PlanPage planPage(List<Plan> found, int limit) {
        return new PlanPage(first(found, limit), next(found, limit, Plan::id));
    }

    /** Depodan bir fazla okunur (limit+1): sonraki sayfa var mı, ayrı COUNT sorgusu olmadan anlaşılır. */
    private static <T> List<T> first(List<T> found, int limit) {
        return found.stream().limit(limit).toList();
    }

    private static <T, C> @Nullable C next(List<T> found, int limit, Function<T, C> cursor) {
        return found.size() > limit ? cursor.apply(found.get(limit - 1)) : null;
    }
}
