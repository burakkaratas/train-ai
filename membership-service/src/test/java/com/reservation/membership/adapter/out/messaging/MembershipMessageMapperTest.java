package com.reservation.membership.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.membership.MembershipStatus;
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
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Üyelikten Avro mesajına (ADR-0104); CHARGE'ın geri kalanı sözleşme testinde. */
class MembershipMessageMapperTest {

    static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    static final UUID CUSTOMER = UUID.randomUUID();
    static final MembershipTerms TERMS = new MembershipTerms(
            Duration.ofHours(24), Duration.ofMinutes(1), Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(7));

    /** Yen'in kuruşu yok (ölçek 0); şema iki hane ister. */
    @Test
    void theFeeIsWrittenAtTheSchemasScale() {
        var command = MembershipMessageMapper.toCharge(pending("JPY", 5), UUID.randomUUID(), NOW);

        assertThat(command.getAmount().getAmount()).isEqualTo(new BigDecimal("500.00"));
        assertThat(command.getAmount().getCurrency()).isEqualTo("JPY");
    }

    @Test
    void theEventCarriesTheWholeMembership() {
        Membership active = pending("TRY", 5).captured(1, TERMS, NOW).orElseThrow();

        MembershipEvent event = event(active);

        assertThat(event.getMembershipId()).isEqualTo(active.id().toString());
        assertThat(event.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(event.getCustomerId()).isEqualTo(CUSTOMER.toString());
        assertThat(event.getProviderId()).isEqualTo(active.providerId().value().toString());
        assertThat(event.getPlanId()).isEqualTo(active.planId().toString());
        assertThat(event.getPlanVersion()).isEqualTo(1);
        assertThat(event.getDiscountPercent()).isEqualTo(10);
        assertThat(event.getEarlyAccessHours()).isEqualTo(24);
        assertThat(event.getMaxOpenHolds()).isEqualTo(5);
        assertThat(event.getValidUntil()).isEqualTo(Instant.parse("2027-01-29T10:00:00Z"));
        assertThat(event.getVersion()).isEqualTo(1);
        assertThat(event.getOccurredAt()).isEqualTo(NOW);
        assertThat(event.getCancelRequested()).isFalse();
        assertThat(event.getStartedAt()).isEqualTo(NOW);
        assertThat(event(pending("TRY", null).captured(1, TERMS, NOW).orElseThrow())
                        .getMaxOpenHolds())
                .isNull();
    }

    @Test
    void theStatusFollowsTheMembership() {
        Membership active = pending("TRY", null).captured(1, TERMS, NOW).orElseThrow();
        Instant end = Instant.parse("2027-01-29T10:00:00Z");
        Membership canceling = active.cancel(NOW);

        assertThat(event(canceling).getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(event(canceling).getCancelRequested()).isTrue();
        assertThat(event(canceling.elapsed(plan("TRY", null), TERMS, end).orElseThrow())
                        .getStatus())
                .isEqualTo(MembershipStatus.CANCELED);
        assertThat(event(active.elapsed(plan("TRY", null), TERMS, end).orElseThrow())
                        .getStatus())
                .isEqualTo(MembershipStatus.PAST_DUE);
        Membership pending = pending("TRY", null);
        assertThatThrownBy(() -> event(pending)).isInstanceOf(SystemException.class);
    }

    /** E-postasız token'la açılan üyelik: alıcı boş, dil varsayılan; bildirim gönderilmez ama olay okunur. */
    @Test
    void aNoticeWithoutAContactHasNoRecipient() {
        Membership active = pending("TRY", null).captured(1, TERMS, NOW).orElseThrow();
        Instant end = Instant.parse("2027-01-29T10:00:00Z");

        for (MembershipNotice notice : MembershipNotice.values()) {
            var event = MembershipMessageMapper.toNotice(notice, active, "Altın", end, UUID.randomUUID());
            assertThat(event.getType().name()).isEqualTo(notice.name());
            assertThat(event.getEmail()).isNull();
            assertThat(event.getCustomerId()).isEqualTo(active.customerId().toString());
            assertThat(event.getLocale()).isEqualTo("tr");
            assertThat(event.getAmount()).isEqualTo(new BigDecimal("500.00"));
        }
    }

    private static MembershipEvent event(Membership membership) {
        Instant validUntil = membership.validUntil();
        return MembershipMessageMapper.toEvent(membership, validUntil == null ? NOW : validUntil, UUID.randomUUID());
    }

    private static Membership pending(String currency, @org.jspecify.annotations.Nullable Integer maxOpenHolds) {
        return Membership.subscribe(
                MembershipId.newId(0), CUSTOMER, Contact.NONE, plan(currency, maxOpenHolds), 1, "card", TERMS, NOW);
    }

    private static Plan plan(String currency, @org.jspecify.annotations.Nullable Integer maxOpenHolds) {
        return Plan.open(
                PlanId.newId(0),
                Requester.user(UUID.randomUUID()),
                "Altın",
                new PlanTerms(Money.of(new BigDecimal("500"), currency), 1, 10, 24, maxOpenHolds),
                NOW);
    }
}
