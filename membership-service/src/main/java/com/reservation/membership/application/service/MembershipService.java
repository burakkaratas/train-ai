package com.reservation.membership.application.service;

import com.reservation.membership.application.port.in.MembershipCommands;
import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.membership.application.port.in.MembershipQueries;
import com.reservation.membership.application.port.out.AccountDeletionRepository;
import com.reservation.membership.application.port.out.MembershipMessages;
import com.reservation.membership.application.port.out.MembershipRepository;
import com.reservation.membership.application.port.out.PlanRepository;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipNotice;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Üyelik use case'leri (ADR-0104). Her değişiklik tek işlem: satır kilitlenir, yeni hâli yazılır, payment'ın komutu ya da
 * üyeliğin olayı aynı işlemde outbox'a girer (ADR-0075).
 */
@Service
@EnableConfigurationProperties(MembershipProperties.class)
class MembershipService implements MembershipCommands, MembershipQueries, MembershipProgress {

    /** Bir turda en çok kaç üyelik ilerletilir; kalanı sonraki turda. */
    static final int BATCH = 100;

    private static final Logger LOG = LoggerFactory.getLogger(MembershipService.class);

    private final MembershipRepository memberships;
    private final PlanRepository plans;
    private final AccountDeletionRepository deletions;
    private final MembershipMessages messages;
    private final MembershipMetrics metrics;
    private final MembershipProperties properties;
    private final TransactionOperations transactions;
    private final Clock clock;

    MembershipService(
            MembershipRepository memberships,
            PlanRepository plans,
            AccountDeletionRepository deletions,
            MembershipMessages messages,
            MembershipMetrics metrics,
            MembershipProperties properties,
            TransactionOperations transactions,
            Clock clock) {
        this.memberships = memberships;
        this.plans = plans;
        this.deletions = deletions;
        this.messages = messages;
        this.metrics = metrics;
        this.properties = properties;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public Membership subscribe(PlanId planId, int planVersion, String paymentMethod, UUID customerId) {
        Plan plan = plans.findById(planId).orElseThrow(() -> Plan.notFound(planId));
        Instant now = now();
        Membership membership = Membership.subscribe(
                MembershipId.newId(clock.millis()),
                customerId,
                plan,
                planVersion,
                paymentMethod,
                properties.terms(),
                now);
        transactions.executeWithoutResult(_ -> {
            deletions.lock(customerId);
            if (deletions.isRequested(customerId)) {
                throw new BusinessException(Reason.CONFLICT, "MBR-BUS-0011");
            }
            if (!memberships.add(membership)) {
                throw new BusinessException(
                        Reason.CONFLICT, "MBR-BUS-0006", plan.providerId().value());
            }
            messages.requestPayment(membership, now);
        });
        metrics.reached(membership.status());
        return membership;
    }

    @Override
    public Membership retryPayment(MembershipId id, String paymentMethod, UUID customerId) {
        return owned(id, customerId, current -> current.retryPayment(paymentMethod, properties.terms(), now()));
    }

    @Override
    public Membership cancel(MembershipId id, UUID customerId) {
        return owned(id, customerId, current -> current.cancel(now()));
    }

    @Override
    public void captured(MembershipId id, int period) {
        progressed(id, current -> current.captured(period, properties.terms(), now()));
    }

    @Override
    public void paymentFailed(MembershipId id, String paymentKey, String reason) {
        progressed(id, current -> current.paymentFailed(paymentKey, reason, properties.terms(), now()));
    }

    @Override
    public int processDue() {
        int processed = 0;
        // Her üyelik kendi işleminde: biri düşerse öncekiler ilerlemiş kalır. Vakti kilitten sonra yeniden bakılır: bu
        // arada sonuç geldiyse ya da başka bir kopya ilerlettiyse dokunulmaz.
        for (MembershipId id : memberships.findDue(now(), BATCH)) {
            if (progressed(id, current -> current.elapsed(planOf(current), properties.terms(), now()))) {
                processed++;
            }
        }
        return processed;
    }

    @Override
    public boolean closeAll(UUID customerId) {
        for (MembershipId id : memberships.findOpen(customerId)) {
            progressed(id, current -> current.terminated(now()));
        }
        return memberships.findOpen(customerId).isEmpty();
    }

    @Override
    public Membership get(MembershipId id, UUID customerId) {
        return memberships
                .findById(id)
                .filter(found -> found.belongsTo(customerId))
                .orElseThrow(() -> Membership.notFound(id));
    }

    @Override
    public MembershipPage list(UUID customerId, @Nullable MembershipId before, int limit) {
        return page(memberships.findByCustomer(customerId, before, limit + 1), limit);
    }

    @Override
    public MembershipPage members(PlanId planId, @Nullable MembershipId before, int limit, Requester requester) {
        if (plans.findById(planId).filter(plan -> plan.isManagedBy(requester)).isEmpty()) {
            throw Plan.notFound(planId);
        }
        return page(memberships.findByPlan(planId, before, limit + 1), limit);
    }

    /** Depodan bir fazla okunur (limit+1): sonraki sayfa var mı, ayrı COUNT sorgusu olmadan anlaşılır. */
    private static MembershipPage page(List<Membership> found, int limit) {
        if (found.size() <= limit) {
            return new MembershipPage(found, null);
        }
        List<Membership> page = found.subList(0, limit);
        return new MembershipPage(page, page.getLast().id());
    }

    /** Müşterinin komutu: üyelik onun değilse 404. */
    private Membership owned(MembershipId id, UUID customerId, Function<Membership, Membership> change) {
        Change done = transactions.execute(_ -> {
            Membership current = memberships
                    .findForUpdate(id)
                    .filter(found -> found.belongsTo(customerId))
                    .orElseThrow(() -> Membership.notFound(id));
            return written(current, change.apply(current));
        });
        return counted(done).after();
    }

    /** payment'ın sonucu ya da saat: üyelik yoksa ya da ilerleyecek bir şey yoksa {@code false}. */
    private boolean progressed(MembershipId id, Function<Membership, Optional<Membership>> change) {
        Optional<Change> done = transactions.execute(_ -> memberships
                .findForUpdate(id)
                .flatMap(current -> change.apply(current).map(next -> written(current, next))));
        done.ifPresentOrElse(
                this::counted,
                () -> LOG.atDebug()
                        .addKeyValue("membership.id", id)
                        .log("Membership missing or already past this step, skipped"));
        return done.isPresent();
    }

    private record Change(Membership before, Membership after) {}

    private Change written(Membership before, Membership after) {
        if (!after.equals(before)) {
            memberships.update(after);
            if (after.payment().inProgress()) {
                messages.requestPayment(after, after.updatedAt());
            }
            messages.publish(after);
            MembershipNotice.of(before, after)
                    .ifPresent(notice ->
                            messages.notify(notice, after, planOf(after).name()));
        }
        return new Change(before, after);
    }

    /** Üyeliğin planı; planlar silinmez. */
    private Plan planOf(Membership membership) {
        return plans.findById(membership.planId()).orElseThrow(() -> Plan.notFound(membership.planId()));
    }

    /** Sayaç işlem bittikten sonra: geri alınan değişiklik sayılmaz. */
    private Change counted(Change change) {
        if (change.before().status() != change.after().status()) {
            metrics.reached(change.after().status());
        }
        return change;
    }

    /** Veritabanının duyarlığı (mikrosaniye): yanıttaki an, sonradan okunanla aynı olsun. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
