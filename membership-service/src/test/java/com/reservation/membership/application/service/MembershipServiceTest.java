package com.reservation.membership.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.membership.application.port.in.MembershipQueries.MembershipPage;
import com.reservation.membership.application.port.out.AccountDeletionRepository;
import com.reservation.membership.application.port.out.MembershipMessages;
import com.reservation.membership.application.port.out.MembershipRepository;
import com.reservation.membership.application.port.out.PlanRepository;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipNotice;
import com.reservation.membership.domain.MembershipStatus;
import com.reservation.membership.domain.MembershipTerms;
import com.reservation.membership.domain.Money;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.error.BusinessException;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.support.TransactionOperations;

class MembershipServiceTest {

    static final Instant NOW = Instant.parse("2026-12-29T10:00:00.123456Z");
    static final Duration RESEND = Duration.ofMinutes(1);
    static final MembershipTerms TERMS = new MembershipTerms(
            Duration.ofHours(24), RESEND, Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(7));
    static final UUID AYSE = UUID.randomUUID();
    static final UUID MEHMET = UUID.randomUUID();

    final Memberships memberships = new Memberships();
    final Messages messages = new Messages();
    final AccountDeletionRepository deletions = Mockito.mock(AccountDeletionRepository.class);
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final PlanRepository plans = Mockito.mock(PlanRepository.class);
    final TestClock clock = new TestClock();
    final MembershipService service = new MembershipService(
            memberships,
            plans,
            deletions,
            messages,
            new MembershipMetrics(OpenTelemetrySdk.builder()
                    .setMeterProvider(SdkMeterProvider.builder()
                            .registerMetricReader(reader)
                            .build())
                    .build()),
            new MembershipProperties(
                    new MembershipProperties.Payment(Duration.ofHours(24), RESEND),
                    new MembershipProperties.Renewal(Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(7))),
            TransactionOperations.withoutTransaction(),
            clock);
    final Plan plan = plan();

    @Test
    void subscribingStoresTheMembershipAndRequestsItsFee() {
        Membership membership = subscribe(AYSE);

        assertThat(service.get(membership.id(), AYSE)).isEqualTo(membership);
        assertThat(membership.createdAt()).as("veritabanının duyarlığında").isEqualTo(NOW);
        assertThat(messages.payments).containsExactly(membership.paymentKey());
        assertThat(messages.published).as("ücreti alınmadı").containsExactly();
        assertThat(counted("pending_payment")).isEqualTo(1);
    }

    /** Aynı sağlayıcıda ikinci açık üyelik yok; ücreti de istenmez. */
    @Test
    void aSecondOpenMembershipIsRefusedWithoutAFee() {
        subscribe(AYSE);

        rejected(() -> subscribe(AYSE), "MBR-BUS-0006");
        assertThat(messages.payments).hasSize(1);
        assertThat(subscribe(MEHMET).customerId()).isEqualTo(MEHMET);
        rejected(() -> service.subscribe(PlanId.newId(1), 1, "card", AYSE), "MBR-BUS-0001");
    }

    @Test
    void theCapturedFeeStartsItOnce() {
        MembershipId id = subscribe(AYSE).id();

        service.captured(id, 1);
        service.captured(id, 1);

        assertThat(service.get(id, AYSE).status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(messages.published).containsExactly("ACTIVE 1");
        assertThat(messages.payments).hasSize(1);
        assertThat(counted("active")).isEqualTo(1);
    }

    @Test
    void aDeclinedFeeIsRetriedByTheCustomer() {
        Membership first = subscribe(AYSE);

        service.paymentFailed(first.id(), first.paymentKey(), "INSUFFICIENT_FUNDS");
        assertThat(service.get(first.id(), AYSE).payment().failure()).isEqualTo("INSUFFICIENT_FUNDS");
        Membership retried = service.retryPayment(first.id(), "card-2", AYSE);

        assertThat(messages.payments).containsExactly(first.paymentKey(), retried.paymentKey());
        assertThat(retried.paymentKey()).isNotEqualTo(first.paymentKey());
        assertThat(counted("pending_payment")).as("durum değişmedi").isEqualTo(1);
    }

    @Test
    void someoneElsesMembershipIsNotFound() {
        MembershipId id = subscribe(AYSE).id();

        rejected(() -> service.get(id, MEHMET), "MBR-BUS-0007");
        rejected(() -> service.cancel(id, MEHMET), "MBR-BUS-0007");
        rejected(() -> service.retryPayment(id, "card", MEHMET), "MBR-BUS-0007");
        rejected(() -> service.get(MembershipId.newId(5), AYSE), "MBR-BUS-0007");
    }

    /** Üyeleri yalnızca planın sahibi ve yönetici görür; başkasına plan yokmuş gibi. Ücreti alınmamış üyelik üye değil. */
    @Test
    void theMembersOfAPlanAreForItsProvider() {
        MembershipId first = subscribe(AYSE).id();
        service.captured(first, 1);
        Requester provider = Requester.user(plan.providerId().value());

        assertThat(service.members(plan.id(), null, 1, provider).items())
                .extracting(Membership::id)
                .containsExactly(first);
        MembershipId second = subscribe(MEHMET).id();
        assertThat(service.members(plan.id(), null, 1, provider).next())
                .as("ücreti alınmadı")
                .isNull();
        service.captured(second, 1);

        MembershipPage page = service.members(plan.id(), null, 1, Requester.administrator(AYSE));
        assertThat(page.next()).isEqualTo(page.items().getFirst().id());
        assertThat(service.members(plan.id(), page.next(), 1, provider).items()).hasSize(1);
        rejected(() -> service.members(plan.id(), null, 1, Requester.user(AYSE)), "MBR-BUS-0001");
        rejected(() -> service.members(PlanId.newId(1), null, 1, provider), "MBR-BUS-0001");
    }

    /** Silinmesi istenmiş hesapta yeni üyelik açılmaz, ücreti de istenmez (ADR-0108). */
    @Test
    void anAccountBeingDeletedCannotSubscribe() {
        Mockito.when(deletions.isRequested(AYSE)).thenReturn(true);

        rejected(() -> subscribe(AYSE), "MBR-BUS-0011");

        assertThat(messages.payments).isEmpty();
        assertThat(subscribe(MEHMET).status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
    }

    /** Hesap silme: sonucu beklenen ücret varken bitmez; sonuç gelince biter ve yayınlanır. Başkasınınkine dokunulmaz. */
    @Test
    void closingAllWaitsForThePaymentInProgress() {
        MembershipId id = subscribe(AYSE).id();
        MembershipId other = subscribe(MEHMET).id();

        assertThat(service.closeAll(AYSE)).isFalse();
        assertThat(service.get(id, AYSE).status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);

        service.captured(id, 1);
        assertThat(service.closeAll(AYSE)).isTrue();
        assertThat(service.closeAll(AYSE)).as("tekrarı").isTrue();
        assertThat(service.get(id, AYSE).status()).isEqualTo(MembershipStatus.CANCELED);
        assertThat(messages.published).containsExactly("ACTIVE 1", "CANCELED 2");
        assertThat(service.get(other, MEHMET).status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
    }

    /** İkinci iptal hiçbir şey yazmaz, yayınlamaz. */
    @Test
    void cancelingTwiceIsPublishedOnce() {
        MembershipId id = subscribe(AYSE).id();
        service.captured(id, 1);

        Membership canceling = service.cancel(id, AYSE);

        assertThat(service.cancel(id, AYSE)).isEqualTo(canceling);
        assertThat(messages.published).containsExactly("ACTIVE 1", "ACTIVE 2");
    }

    /** Saat: sonucu gelmeyen komut yeniden gider, ödenmeyen düşer, dönemi biten kapanır; vakti gelmeyene dokunulmaz. */
    @Test
    void theClockMovesTheDueMemberships() {
        Membership waiting = subscribe(AYSE);
        assertThat(service.processDue()).isZero();

        clock.now = NOW.plus(RESEND);
        assertThat(service.processDue()).isEqualTo(1);
        assertThat(messages.payments).containsExactly(waiting.paymentKey(), waiting.paymentKey());

        Membership declined = subscribe(MEHMET);
        service.paymentFailed(declined.id(), declined.paymentKey(), "x");
        service.captured(waiting.id(), 1);
        clock.now = NOW.plus(Duration.ofDays(60));
        assertThat(service.processDue()).isEqualTo(2);
        assertThat(service.get(declined.id(), MEHMET).status()).isEqualTo(MembershipStatus.EXPIRED);
        assertThat(service.get(waiting.id(), AYSE).status()).isEqualTo(MembershipStatus.PAST_DUE);
        assertThat(messages.payments)
                .last()
                .isEqualTo(service.get(waiting.id(), AYSE).paymentKey());
        assertThat(service.processDue()).isZero();
    }

    /** Bir yenilemenin tamamı: hoş geldin, hatırlatma, alınamayan ücret, süre aşımı; her biri bir kez bildirilir. */
    @Test
    void aRenewalIsRemindedRetriedAndNotified() {
        MembershipId id = subscribe(AYSE).id();
        service.captured(id, 1);
        assertThat(messages.notices).containsExactly("WELCOME Altın");

        Instant end = Instant.parse("2027-01-29T10:00:00.123456Z");
        clock.now = end.minus(Duration.ofDays(7));
        assertThat(service.processDue()).isEqualTo(1);
        assertThat(service.processDue()).isZero();
        clock.now = end;
        assertThat(service.processDue()).isEqualTo(1);
        service.paymentFailed(id, service.get(id, AYSE).paymentKey(), "INSUFFICIENT_FUNDS");
        clock.now = end.plus(Duration.ofDays(1));
        assertThat(service.processDue()).isEqualTo(1);
        service.paymentFailed(id, service.get(id, AYSE).paymentKey(), "INSUFFICIENT_FUNDS");
        clock.now = end.plus(Duration.ofDays(7));
        assertThat(service.processDue()).isEqualTo(1);

        assertThat(service.get(id, AYSE).status()).isEqualTo(MembershipStatus.EXPIRED);
        assertThat(messages.payments).hasSize(3).doesNotHaveDuplicates();
        assertThat(messages.notices)
                .containsExactly("WELCOME Altın", "RENEWAL_REMINDER Altın", "PAYMENT_FAILED Altın", "EXPIRED Altın");
    }

    /** Üyelik listeye girdikten sonra başka bir kopya ilerlettiyse iş saymaz. */
    @Test
    void aMembershipMovedMeanwhileIsLeftAlone() {
        MembershipId id = subscribe(AYSE).id();
        clock.now = NOW.plus(RESEND);
        memberships.beforeLock = () -> memberships.rows.computeIfPresent(
                id, (_, row) -> row.captured(1, TERMS, clock.now).orElse(row));

        assertThat(service.processDue()).isZero();
        assertThat(messages.payments).hasSize(1);
    }

    @Test
    void theCustomersMembershipsArePagedNewestFirst() {
        List<MembershipId> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Membership opened = subscribe(AYSE);
            service.paymentFailed(opened.id(), opened.paymentKey(), "x");
            service.cancel(opened.id(), AYSE);
            ids.addFirst(opened.id());
            clock.now = clock.now.plusSeconds(1);
        }
        subscribe(MEHMET);

        MembershipPage page = service.list(AYSE, null, 2);
        assertThat(page.items()).extracting(Membership::id).containsExactlyElementsOf(ids.subList(0, 2));
        assertThat(page.next()).isEqualTo(ids.get(1));
        MembershipPage last = service.list(AYSE, page.next(), 2);
        assertThat(last.items()).extracting(Membership::id).containsExactly(ids.getLast());
        assertThat(last.next()).isNull();
        assertThat(service.list(AYSE, null, 3).next()).as("tam sayfa").isNull();
    }

    private Membership subscribe(UUID customer) {
        return service.subscribe(plan.id(), 1, "card", customer);
    }

    private Plan plan() {
        Plan opened = Plan.open(
                PlanId.newId(0),
                Requester.user(UUID.randomUUID()),
                "Altın",
                new PlanTerms(Money.of(BigDecimal.TEN, "TRY"), 1, 10, 0, null),
                NOW);
        Mockito.when(plans.findById(opened.id())).thenReturn(Optional.of(opened));
        return opened;
    }

    private long counted(String status) {
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(MembershipMetrics.INSTRUMENT))
                .flatMap(metric -> metric.getLongSumData().getPoints().stream())
                .filter(point -> status.equals(point.getAttributes().get(MembershipMetrics.STATUS)))
                .mapToLong(point -> point.getValue())
                .sum();
    }

    private static void rejected(ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    /** Nanosaniyeli saat: yazılan an veritabanının duyarlığına kesilmeli. */
    static final class TestClock extends Clock {

        Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.plusNanos(789);
        }
    }

    static final class Messages implements MembershipMessages {

        final List<String> payments = new ArrayList<>();
        final List<String> published = new ArrayList<>();
        final List<String> notices = new ArrayList<>();

        @Override
        public void requestPayment(Membership membership, Instant issuedAt) {
            payments.add(membership.paymentKey());
        }

        /** Gerçeği gibi: başlamamış üyelik yayınlanmaz. */
        @Override
        public void publish(Membership membership) {
            if (membership.validUntil() != null) {
                published.add(membership.status() + " " + membership.revision());
            }
        }

        @Override
        public void notify(MembershipNotice notice, Membership membership, String planName) {
            notices.add(notice + " " + planName);
        }
    }

    /** Bellekte: tablonun kısmi tekil indeksi gibi davranır. */
    static final class Memberships implements MembershipRepository {

        final Map<MembershipId, Membership> rows = new LinkedHashMap<>();
        Runnable beforeLock = () -> {};

        @Override
        public boolean add(Membership membership) {
            boolean open = rows.values().stream()
                    .anyMatch(row -> row.status().isOpen()
                            && row.customerId().equals(membership.customerId())
                            && row.providerId().equals(membership.providerId()));
            if (open) {
                return false;
            }
            rows.put(membership.id(), membership);
            return true;
        }

        @Override
        public void update(Membership membership) {
            assertThat(rows.put(membership.id(), membership)).isNotNull();
        }

        @Override
        public Optional<Membership> findById(MembershipId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<Membership> findForUpdate(MembershipId id) {
            beforeLock.run();
            return findById(id);
        }

        @Override
        public List<Membership> findByCustomer(UUID customerId, @Nullable MembershipId before, int limit) {
            return rows.values().stream()
                    .filter(row -> row.belongsTo(customerId))
                    .filter(row -> before == null || row.id().toString().compareTo(before.toString()) < 0)
                    .sorted(Comparator.comparing((Membership row) -> row.id().toString())
                            .reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<Membership> findByPlan(PlanId planId, @Nullable MembershipId before, int limit) {
            return rows.values().stream()
                    .filter(row -> row.planId().equals(planId) && row.startedAt() != null)
                    .filter(row -> before == null || row.id().toString().compareTo(before.toString()) < 0)
                    .sorted(Comparator.comparing((Membership row) -> row.id().toString())
                            .reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<MembershipId> findOpen(UUID customerId) {
            return rows.values().stream()
                    .filter(row -> row.belongsTo(customerId) && row.status().isOpen())
                    .map(Membership::id)
                    .toList();
        }

        @Override
        public List<MembershipId> findDue(Instant now, int limit) {
            return rows.values().stream()
                    .filter(row -> row.dueAt() != null && !row.dueAt().isAfter(now))
                    .map(Membership::id)
                    .limit(limit)
                    .toList();
        }
    }
}
