package com.reservation.membership.adapter.out.messaging;

import com.reservation.membership.domain.Contact;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipTerms;
import com.reservation.membership.domain.Money;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.test.AbstractOutboxIT;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;

/** Outbox'ın tutarlılığı bu servisin veritabanında ve topic'inde (ADR-0075), üyeliğin olayıyla. */
class OutboxIT extends AbstractOutboxIT {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final MembershipTerms TERMS = new MembershipTerms(
            Duration.ofHours(24), Duration.ofMinutes(1), Duration.ofDays(7), Duration.ofDays(1), Duration.ofDays(7));

    @Override
    protected String topic() {
        return OutboxMembershipMessages.EVENTS;
    }

    @Override
    protected SpecificRecord event(UUID eventId, String key) {
        Plan plan = Plan.open(
                PlanId.newId(0),
                Requester.user(UUID.randomUUID()),
                "Altın",
                new PlanTerms(Money.of(BigDecimal.TEN, "TRY"), 1, 10, 0, null),
                NOW);
        Membership active = Membership.subscribe(
                        new MembershipId(UUID.fromString(key)),
                        UUID.randomUUID(),
                        Contact.NONE,
                        plan,
                        1,
                        "card",
                        TERMS,
                        NOW)
                .captured(1, TERMS, NOW)
                .orElseThrow();
        return MembershipMessageMapper.toEvent(active, Objects.requireNonNull(active.validUntil()), eventId);
    }
}
