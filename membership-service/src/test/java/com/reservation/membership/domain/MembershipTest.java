package com.reservation.membership.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.membership.domain.Membership.PaymentTerms;
import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class MembershipTest {

    static final Instant NOW = Instant.parse("2027-01-31T10:00:00Z");
    static final Duration WINDOW = Duration.ofHours(24);
    static final Duration RESEND = Duration.ofMinutes(1);
    static final UUID AYSE = UUID.randomUUID();
    static final Requester ORHAN = Requester.user(UUID.randomUUID());

    final Plan plan = Plan.open(PlanId.newId(0), ORHAN, "Altın", terms(100), NOW);
    final Membership pending = subscribe(plan, 1);

    @Test
    void aNewMembershipWaitsForItsFirstPayment() {
        assertThat(pending.status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
        assertThat(pending.providerId()).isEqualTo(plan.providerId());
        assertThat(pending.version()).isEqualTo(plan.current());
        assertThat(pending.payment().inProgress()).isTrue();
        assertThat(pending.payBy()).isEqualTo(NOW.plus(WINDOW));
        assertThat(pending.validUntil()).isNull();
        assertThat(pending.dueAt()).isEqualTo(NOW.plus(RESEND));
        assertThat(pending.paymentKey()).isEqualTo("membership:" + pending.id() + ":1:1");
    }

    /** Müşteri görmediği ücreti ödemez; kapanan plan yeni üye almaz. */
    @Test
    void onlyTheSeenVersionOfAnOpenPlanIsJoined() {
        Plan changed = plan.publish(terms(200), ORHAN, NOW);

        rejected(() -> subscribe(changed, 1), "MBR-BUS-0005");
        assertThat(subscribe(changed, 2).version()).isEqualTo(changed.current());
        rejected(() -> subscribe(plan.close(ORHAN, NOW), 1), "MBR-BUS-0004");
    }

    /** Dönem takvim ayıyla: 31 Ocak'ın bir ay sonrası Şubat'ın son günü. */
    @Test
    void thePaymentStartsThePeriod() {
        Membership active = active();

        assertThat(active.status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(active.startedAt()).isEqualTo(NOW);
        assertThat(active.validUntil()).isEqualTo(Instant.parse("2027-02-28T10:00:00Z"));
        assertThat(active.dueAt()).isEqualTo(active.validUntil());
        assertThat(active.payment().inProgress()).isFalse();
        assertThat(active.revision()).isEqualTo(1);
        assertThat(active.captured(1, NOW)).as("tekrar gelen sonuç").isEmpty();
        assertThat(pending.captured(2, NOW)).as("başka dönemin sonucu").isEmpty();
    }

    @Test
    void aDeclinedPaymentDoesNotStartTheMembershipAndIsRetriedWithANewKey() {
        Membership declined = pending.paymentFailed(pending.paymentKey(), "INSUFFICIENT_FUNDS", NOW)
                .orElseThrow();

        assertThat(declined.status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
        assertThat(declined.payment().failure()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(declined.dueAt()).isEqualTo(declined.payBy());

        Membership retried = declined.retryPayment("card-2", RESEND, NOW.plusSeconds(5));
        assertThat(retried.payment()).isEqualTo(new PeriodPayment(2, "card-2", NOW.plusSeconds(65), null));
        assertThat(retried.paymentKey()).endsWith(":1:2");
        assertThat(retried.payBy()).isEqualTo(pending.payBy());
    }

    /** Eski denemenin tekrar gelen reddi, süren yeni denemeyi bitmiş göstermez; parası alınan eski deneme ise sayılır. */
    @Test
    void aLateResultOfAnEarlierAttemptOnlyCountsWhenTheMoneyWasTaken() {
        String first = pending.paymentKey();
        Membership retried =
                pending.paymentFailed(first, "x", NOW).orElseThrow().retryPayment("card", RESEND, NOW);

        assertThat(retried.paymentFailed(first, "x", NOW)).isEmpty();
        assertThat(retried.captured(1, NOW).orElseThrow().status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(active().paymentFailed(first, "x", NOW)).isEmpty();
    }

    @Test
    void aPaymentIsRetriedOnlyWhileItIsAwaited() {
        Membership declined = declined();

        rejected(() -> pending.retryPayment("card", RESEND, NOW), "MBR-BUS-0008");
        rejected(() -> active().retryPayment("card", RESEND, NOW), "MBR-BUS-0008");
        rejected(() -> declined.retryPayment("card", RESEND, declined.payBy()), "MBR-BUS-0008");
        assertThat(declined.retryPayment("card", RESEND, declined.payBy().minusMillis(1))
                        .payment()
                        .inProgress())
                .isTrue();
    }

    @Test
    void aCanceledActiveMembershipRunsUntilItsPeriodEnds() {
        Membership canceling = active().cancel(NOW.plusSeconds(1));

        assertThat(canceling.status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(canceling.cancelRequestedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(canceling.revision()).isEqualTo(2);
        assertThat(canceling.cancel(NOW.plusSeconds(9))).as("tekrarı").isSameAs(canceling);

        Instant end = Instant.parse("2027-02-28T10:00:00Z");
        assertThat(canceling.elapsed(RESEND, end.minusMillis(1))).isEmpty();
        Membership ended = canceling.elapsed(RESEND, end).orElseThrow();
        assertThat(ended.status()).isEqualTo(MembershipStatus.CANCELED);
        assertThat(ended.validUntil()).isEqualTo(end);
        assertThat(ended.dueAt()).isNull();
    }

    /** Ödeme sürerken vazgeçilemez: para alınmış olabilir. */
    @Test
    void aMembershipIsNotCanceledWhileItsPaymentIsInProgress() {
        rejected(() -> pending.cancel(NOW), "MBR-BUS-0009");

        Membership canceled = declined().cancel(NOW);
        assertThat(canceled.status()).isEqualTo(MembershipStatus.CANCELED);
        assertThat(canceled.dueAt()).isNull();
        rejected(() -> canceled.cancel(NOW), "MBR-BUS-0009");
    }

    /** İlk ücret süresinde alınamazsa düşer; ödeme sürüyorsa düşmez, komut aynı anahtarla yeniden gönderilir. */
    @Test
    void anUnpaidMembershipExpiresButNotWhileAPaymentIsInProgress() {
        Instant late = NOW.plus(WINDOW).plusSeconds(1);
        Membership resent = pending.elapsed(RESEND, late).orElseThrow();

        assertThat(resent.status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
        assertThat(resent.paymentKey()).isEqualTo(pending.paymentKey());
        assertThat(resent.dueAt()).isEqualTo(late.plus(RESEND));

        assertThat(declined().elapsed(RESEND, late).orElseThrow().status()).isEqualTo(MembershipStatus.EXPIRED);
        assertThat(resent.captured(1, late).orElseThrow().status()).isEqualTo(MembershipStatus.ACTIVE);
    }

    @Test
    void anUnrenewedPeriodIsPastDueAndCanBeCanceled() {
        Membership active = active();
        Membership pastDue =
                active.elapsed(RESEND, Instant.parse("2027-02-28T10:00:00Z")).orElseThrow();

        assertThat(pastDue.status()).isEqualTo(MembershipStatus.PAST_DUE);
        assertThat(pastDue.dueAt()).isNull();
        assertThat(pastDue.elapsed(RESEND, NOW.plus(Duration.ofDays(400)))).isEmpty();
        assertThat(pastDue.cancel(NOW).status()).isEqualTo(MembershipStatus.CANCELED);
    }

    @Test
    void onlyItsCustomerOwnsIt() {
        assertThat(pending.belongsTo(AYSE)).isTrue();
        assertThat(pending.belongsTo(UUID.randomUUID())).isFalse();
    }

    private Membership active() {
        return pending.captured(1, NOW).orElseThrow();
    }

    private Membership declined() {
        return pending.paymentFailed(pending.paymentKey(), "x", NOW).orElseThrow();
    }

    private static Membership subscribe(Plan plan, int seen) {
        return Membership.subscribe(
                MembershipId.newId(0), AYSE, plan, seen, "card", new PaymentTerms(WINDOW, RESEND), NOW);
    }

    private static PlanTerms terms(int amount) {
        return new PlanTerms(Money.of(BigDecimal.valueOf(amount), "TRY"), 1, 10, 24, null);
    }

    private static void rejected(ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo(code));
    }
}
