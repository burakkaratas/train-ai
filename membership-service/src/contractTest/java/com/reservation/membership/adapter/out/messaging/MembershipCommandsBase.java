package com.reservation.membership.adapter.out.messaging;

import com.reservation.membership.domain.Contact;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipNotice;
import com.reservation.membership.domain.MembershipTerms;
import com.reservation.membership.domain.Money;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * membership'in mesajlarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0104, ADR-0105, ADR-0106, ADR-0107): payment, inventory,
 * notification ve reporting için. Tetik yayıncıyı ({@link OutboxMembershipMessages}) gerçek eşlemesiyle çağırır, broker yerine platformun outbox'ı yakalar.
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class MembershipCommandsBase {

    static final Instant AT = Instant.parse("2026-12-29T10:01:00Z");
    static final Instant END = Instant.parse("2027-01-29T10:01:00Z");
    static final MembershipTerms TERMS = new MembershipTerms(
            Duration.ofHours(24), Duration.ofMinutes(1), Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(7));

    @Autowired
    SentMessages sent;

    private OutboxMembershipMessages messages;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        messages = new OutboxMembershipMessages(sent.outbox());
    }

    public void chargeMembership() {
        messages.requestPayment(subscribed(null), AT);
    }

    /** Ücreti alınan ilk dönem, inventory'nin kopyası için (ADR-0105). */
    public void activateMembership() {
        messages.publish(subscribed(30).captured(1, TERMS, AT).orElseThrow());
    }

    /** İptali istenen üyelik dönem sonunda kapandı, reporting'in ayrılma sayısı için (ADR-0107). */
    public void endMembership() {
        messages.publish(subscribed(30)
                .captured(1, TERMS, AT)
                .flatMap(active -> active.cancel(AT).elapsed(plan(30), TERMS, END))
                .orElseThrow());
    }

    /** Dönem bitmeden: yürürlükteki 2. sürüm bildirilir (ADR-0106). */
    public void remindRenewal() {
        messages.notify(MembershipNotice.RENEWAL_REMINDER, reminded(), "Altın");
    }

    /** Dönem bitti, yeni dönemin ücreti reddedildi. */
    public void failRenewal() {
        Membership renewing = reminded().elapsed(changed(), TERMS, END).orElseThrow();
        messages.notify(
                MembershipNotice.PAYMENT_FAILED,
                renewing.paymentFailed(renewing.paymentKey(), "INSUFFICIENT_FUNDS", TERMS, END)
                        .orElseThrow(),
                "Altın");
    }

    private static Membership reminded() {
        return subscribed(30)
                .captured(1, TERMS, AT)
                .flatMap(active -> active.elapsed(changed(), TERMS, END.minus(TERMS.reminder())))
                .orElseThrow();
    }

    private static Plan changed() {
        return plan(30).publish(
                        new PlanTerms(Money.of(new BigDecimal("179.90"), "TRY"), 1, 10, 24, 30),
                        Requester.user(uuid("a1")),
                        AT);
    }

    private static Plan plan(@Nullable Integer maxOpenHolds) {
        return Plan.open(
                new PlanId(uuid("61")),
                Requester.user(uuid("a1")),
                "Altın",
                new PlanTerms(Money.of(new BigDecimal("149.90"), "TRY"), 1, 10, 24, maxOpenHolds),
                AT);
    }

    private static Membership subscribed(@Nullable Integer maxOpenHolds) {
        return Membership.subscribe(
                new MembershipId(uuid("71")),
                UUID.fromString("44444444-4444-4444-8444-444444444444"),
                new Contact("john@reservation.test", "en"),
                plan(maxOpenHolds),
                1,
                "card",
                TERMS,
                AT);
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
