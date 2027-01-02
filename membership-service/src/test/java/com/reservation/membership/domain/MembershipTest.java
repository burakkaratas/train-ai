package com.reservation.membership.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    static final MembershipTerms TERMS =
            new MembershipTerms(WINDOW, RESEND, Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(7));
    /** 31 Ocak'ta başlayan bir aylık dönemin sonu ve hatırlatması. */
    static final Instant END = Instant.parse("2027-02-28T10:00:00Z");

    static final Instant REMINDER = Instant.parse("2027-02-21T10:00:00Z");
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

    /** Hesap silinince (ADR-0108) üyelik dönem sonu beklenmeden biter; ödeme sürerken ve kapanmışken dokunulmaz. */
    @Test
    void aTerminatedMembershipEndsAtOnce() {
        Instant later = NOW.plusSeconds(60);
        assertThat(pending.terminated(later)).as("ödemesi sürüyor").isEmpty();

        Membership ended = active().terminated(later).orElseThrow();
        assertThat(ended.status()).isEqualTo(MembershipStatus.CANCELED);
        assertThat(ended.validUntil()).isEqualTo(later);
        assertThat(ended.cancelRequestedAt()).isEqualTo(later);
        assertThat(ended.dueAt()).isNull();
        assertThat(ended.revision()).isEqualTo(2);
        assertThat(ended.terminated(later)).as("tekrarı").isEmpty();

        Membership canceling = active().cancel(NOW.plusSeconds(1));
        assertThat(canceling.terminated(later).orElseThrow().cancelRequestedAt())
                .as("önceki iptalin anı kalır")
                .isEqualTo(NOW.plusSeconds(1));
        Instant afterTheEnd = Instant.parse("2027-04-01T10:00:00Z");
        assertThat(active().terminated(afterTheEnd).orElseThrow().validUntil())
                .as("geçmiş dönem uzamaz")
                .isEqualTo(Instant.parse("2027-02-28T10:00:00Z"));
        assertThat(declined().terminated(later).orElseThrow().validUntil()).isNull();
    }

    /** Dönem takvim ayıyla: 31 Ocak'ın bir ay sonrası Şubat'ın son günü. */
    @Test
    void thePaymentStartsThePeriod() {
        Membership active = active();

        assertThat(active.status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(active.startedAt()).isEqualTo(NOW);
        assertThat(active.validUntil()).isEqualTo(Instant.parse("2027-02-28T10:00:00Z"));
        assertThat(active.dueAt()).as("hatırlatma").isEqualTo(Instant.parse("2027-02-21T10:00:00Z"));
        assertThat(active.payment().inProgress()).isFalse();
        assertThat(active.revision()).isEqualTo(1);
        assertThat(active.captured(1, TERMS, NOW)).as("tekrar gelen sonuç").isEmpty();
        assertThat(pending.captured(2, TERMS, NOW)).as("başka dönemin sonucu").isEmpty();
    }

    @Test
    void aDeclinedPaymentDoesNotStartTheMembershipAndIsRetriedWithANewKey() {
        Membership declined = pending.paymentFailed(pending.paymentKey(), "INSUFFICIENT_FUNDS", TERMS, NOW)
                .orElseThrow();

        assertThat(declined.status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
        assertThat(declined.payment().failure()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(declined.dueAt()).isEqualTo(declined.payBy());

        Membership retried = declined.retryPayment("card-2", TERMS, NOW.plusSeconds(5));
        assertThat(retried.payment()).isEqualTo(new PeriodPayment(2, "card-2", NOW.plusSeconds(65), null, null));
        assertThat(retried.paymentKey()).endsWith(":1:2");
        assertThat(retried.payBy()).isEqualTo(pending.payBy());
    }

    /** Eski denemenin tekrar gelen reddi, süren yeni denemeyi bitmiş göstermez; parası alınan eski deneme ise sayılır. */
    @Test
    void aLateResultOfAnEarlierAttemptOnlyCountsWhenTheMoneyWasTaken() {
        String first = pending.paymentKey();
        Membership retried =
                pending.paymentFailed(first, "x", TERMS, NOW).orElseThrow().retryPayment("card", TERMS, NOW);

        assertThat(retried.paymentFailed(first, "x", TERMS, NOW)).isEmpty();
        assertThat(retried.captured(1, TERMS, NOW).orElseThrow().status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(active().paymentFailed(first, "x", TERMS, NOW)).isEmpty();
    }

    @Test
    void aPaymentIsRetriedOnlyWhileItIsAwaited() {
        Membership declined = declined();

        rejected(() -> pending.retryPayment("card", TERMS, NOW), "MBR-BUS-0008");
        rejected(() -> active().retryPayment("card", TERMS, NOW), "MBR-BUS-0008");
        rejected(() -> declined.retryPayment("card", TERMS, declined.payBy()), "MBR-BUS-0008");
        assertThat(declined.retryPayment("card", TERMS, declined.payBy().minusMillis(1))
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
        assertThat(canceling.elapsed(plan, TERMS, end.minusMillis(1))).isEmpty();
        Membership ended = canceling.elapsed(plan, TERMS, end).orElseThrow();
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
        Membership resent = pending.elapsed(plan, TERMS, late).orElseThrow();

        assertThat(resent.status()).isEqualTo(MembershipStatus.PENDING_PAYMENT);
        assertThat(resent.paymentKey()).isEqualTo(pending.paymentKey());
        assertThat(resent.dueAt()).isEqualTo(late.plus(RESEND));

        assertThat(declined().elapsed(plan, TERMS, late).orElseThrow().status()).isEqualTo(MembershipStatus.EXPIRED);
        assertThat(resent.captured(1, TERMS, late).orElseThrow().status()).isEqualTo(MembershipStatus.ACTIVE);
    }

    /** Hatırlatma yürürlükteki sürümü sabitler: sonradan yayınlanan sürüm bu yenilemede geçmez. */
    @Test
    void theReminderFixesTheVersionTheMembershipRenewsWith() {
        Plan second = plan.publish(terms(200), ORHAN, NOW);
        Membership active = active();
        assertThat(active.elapsed(second, TERMS, REMINDER.minusMillis(1))).isEmpty();

        Membership reminded = active.elapsed(second, TERMS, REMINDER).orElseThrow();
        assertThat(reminded.status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(reminded.version()).as("dönem sonuna kadar kendi sürümü").isEqualTo(plan.current());
        assertThat(reminded.renewal()).isEqualTo(new Renewal(null, second.current()));
        assertThat(reminded.dueAt()).isEqualTo(END);
        assertThat(MembershipNotice.of(active, reminded)).contains(MembershipNotice.RENEWAL_REMINDER);

        Plan third = second.publish(terms(300), ORHAN, NOW);
        Membership renewing = reminded.elapsed(third, TERMS, END).orElseThrow();
        assertThat(renewing.version()).isEqualTo(second.current());
        assertThat(renewing.status()).isEqualTo(MembershipStatus.PAST_DUE);
        assertThat(renewing.paymentKey()).endsWith(":2:1");
        assertThat(renewing.payment().inProgress()).isTrue();
        assertThat(renewing.payBy()).isEqualTo(END.plus(Duration.ofDays(7)));
        assertThat(renewing.renewal()).isEqualTo(Renewal.NONE);
        assertThat(renewing.validUntil()).as("avantaj bitti").isEqualTo(END);
        assertThat(MembershipNotice.of(reminded, renewing)).isEmpty();
    }

    /** Hatırlatılamayan yenileme (iş o arada çalışmadı) müşterinin bildiği ücretle: kendi sürümü. */
    @Test
    void anUnremindedMembershipRenewsWithItsOwnVersion() {
        Plan second = plan.publish(terms(200), ORHAN, NOW);

        assertThat(active().elapsed(second, TERMS, END).orElseThrow().version()).isEqualTo(plan.current());
    }

    /** Yeni dönem ücretin alındığı anda başlar; ilk üyelik anı değişmez. */
    @Test
    void theRenewalFeeStartsTheNextPeriod() {
        Membership renewing = renewing();
        Instant paid = END.plusSeconds(20);

        assertThat(renewing.captured(1, TERMS, paid))
                .as("önceki dönemin tekrarı")
                .isEmpty();
        Membership renewed = renewing.captured(2, TERMS, paid).orElseThrow();
        assertThat(renewed.status()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(renewed.startedAt()).isEqualTo(NOW);
        assertThat(renewed.validUntil()).isEqualTo(Instant.parse("2027-03-28T10:00:20Z"));
        assertThat(renewed.dueAt()).isEqualTo(Instant.parse("2027-03-21T10:00:20Z"));
        assertThat(MembershipNotice.of(renewing, renewed)).isEmpty();
    }

    /** Alınamayan yenileme ücreti günde bir yeniden denenir, yalnızca ilki bildirilir; yedinci günde üyelik düşer. */
    @Test
    void aFailedRenewalIsRetriedUntilItsDeadline() {
        Membership renewing = renewing();
        Membership failed =
                renewing.paymentFailed(renewing.paymentKey(), "x", TERMS, END).orElseThrow();
        assertThat(failed.status()).isEqualTo(MembershipStatus.PAST_DUE);
        assertThat(MembershipNotice.of(renewing, failed)).contains(MembershipNotice.PAYMENT_FAILED);

        int attempts = 1;
        Instant now = END;
        while (failed.payment().retryAt() != null) {
            now = now.plus(Duration.ofDays(1));
            assertThat(failed.dueAt()).isEqualTo(now);
            assertThat(failed.elapsed(plan, TERMS, now.minusMillis(1))).isEmpty();
            Membership retried = failed.elapsed(plan, TERMS, now).orElseThrow();
            attempts++;
            assertThat(retried.paymentKey()).endsWith(":2:" + attempts);
            assertThat(retried.payment().method()).isEqualTo("card");
            failed =
                    retried.paymentFailed(retried.paymentKey(), "x", TERMS, now).orElseThrow();
            assertThat(MembershipNotice.of(retried, failed)).isEmpty();
        }

        assertThat(attempts).isEqualTo(7);
        assertThat(failed.dueAt()).isEqualTo(failed.payBy());
        Membership expired = failed.elapsed(plan, TERMS, failed.payBy()).orElseThrow();
        assertThat(expired.status()).isEqualTo(MembershipStatus.EXPIRED);
        assertThat(MembershipNotice.of(failed, expired)).contains(MembershipNotice.EXPIRED);
    }

    /** İş bir süre çalışmadıysa: yeniden denemenin de sürenin de vakti geçmiş, üyelik düşer. */
    @Test
    void aRetryMissedPastTheDeadlineExpires() {
        Membership renewing = renewing();
        Membership failed =
                renewing.paymentFailed(renewing.paymentKey(), "x", TERMS, END).orElseThrow();

        assertThat(failed.elapsed(plan, TERMS, failed.payBy()).orElseThrow().status())
                .isEqualTo(MembershipStatus.EXPIRED);
        Membership resent = renewing.elapsed(plan, TERMS, failed.payBy()).orElseThrow();
        assertThat(resent.status())
                .as("sonuç bekleniyor: para alınmış olabilir")
                .isEqualTo(MembershipStatus.PAST_DUE);
        assertThat(resent.paymentKey()).isEqualTo(renewing.paymentKey());
    }

    /** Müşteri başka yöntemle öder ya da vazgeçer; sonraki denemeler onun son yöntemiyle. */
    @Test
    void thePastDueCustomerPaysOrCancels() {
        Membership renewing = renewing();
        rejected(() -> renewing.cancel(END), "MBR-BUS-0009");
        Membership failed =
                renewing.paymentFailed(renewing.paymentKey(), "x", TERMS, END).orElseThrow();

        Membership retried = failed.retryPayment("card-2", TERMS, END);
        assertThat(retried.payment()).isEqualTo(new PeriodPayment(2, "card-2", END.plus(RESEND), null, null));
        assertThat(failed.cancel(END).status()).isEqualTo(MembershipStatus.CANCELED);
        assertThat(failed.cancel(END).dueAt()).isNull();
        assertThat(MembershipNotice.of(failed, failed.cancel(END))).isEmpty();
    }

    /** Kapatılan plan yenilenmez: hatırlatma ve ücret yok, üyelik dönem sonunda biter. */
    @Test
    void aClosedPlanIsNotRenewed() {
        Plan closed = plan.close(ORHAN, NOW);
        Membership active = active();

        Membership unreminded = active.elapsed(closed, TERMS, REMINDER).orElseThrow();
        assertThat(MembershipNotice.of(active, unreminded)).isEmpty();
        assertThat(unreminded.dueAt()).isEqualTo(END);
        Membership ended = unreminded.elapsed(closed, TERMS, END).orElseThrow();
        assertThat(ended.status()).isEqualTo(MembershipStatus.EXPIRED);
        assertThat(MembershipNotice.of(unreminded, ended)).contains(MembershipNotice.EXPIRED);
        assertThat(active.cancel(NOW).elapsed(closed, TERMS, END).orElseThrow().status())
                .isEqualTo(MembershipStatus.CANCELED);
    }

    /** İptal hatırlatmayı da kaldırır; ekranda görülen sonuçlar (ilk ücretin reddi, süresi dolan istek) bildirilmez. */
    @Test
    void onlyWhatTheCustomerCannotSeeIsNotified() {
        Membership canceling = active().cancel(NOW);
        assertThat(canceling.renewal()).isEqualTo(Renewal.NONE);
        assertThat(canceling.dueAt()).isEqualTo(END);
        assertThat(MembershipNotice.of(active(), canceling)).isEmpty();
        assertThat(MembershipNotice.of(pending, active())).contains(MembershipNotice.WELCOME);

        Membership declined = declined();
        assertThat(declined.payment().retryAt()).as("ilk ücreti müşteri dener").isNull();
        assertThat(MembershipNotice.of(pending, declined)).isEmpty();
        assertThat(MembershipNotice.of(
                        declined,
                        declined.elapsed(plan, TERMS, declined.payBy()).orElseThrow()))
                .isEmpty();
    }

    @Test
    void onlyItsCustomerOwnsIt() {
        assertThat(pending.belongsTo(AYSE)).isTrue();
        assertThat(pending.belongsTo(UUID.randomUUID())).isFalse();
    }

    private Membership renewing() {
        return active().elapsed(plan, TERMS, END).orElseThrow();
    }

    private Membership active() {
        return pending.captured(1, TERMS, NOW).orElseThrow();
    }

    private Membership declined() {
        return pending.paymentFailed(pending.paymentKey(), "x", TERMS, NOW).orElseThrow();
    }

    private static Membership subscribe(Plan plan, int seen) {
        return Membership.subscribe(MembershipId.newId(0), AYSE, plan, seen, "card", TERMS, NOW);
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
