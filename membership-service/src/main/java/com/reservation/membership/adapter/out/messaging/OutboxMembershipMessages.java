package com.reservation.membership.adapter.out.messaging;

import com.reservation.membership.application.port.out.MembershipMessages;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipNotice;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Üyeliğin olayları ve ödeme komutları outbox üzerinden (ADR-0075, ADR-0104). Anahtar üyeliğin kimliği. */
@Component
class OutboxMembershipMessages implements MembershipMessages {

    static final String EVENTS = "membership.events";
    static final String NOTICES = "membership-notice.events";
    static final String PAYMENT_COMMANDS = "membership-payment.commands";

    private final Outbox outbox;

    OutboxMembershipMessages(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void requestPayment(Membership membership, Instant issuedAt) {
        var command = MembershipMessageMapper.toCharge(membership, UUID.randomUUID(), issuedAt);
        outbox.add(PAYMENT_COMMANDS, command.getMembershipId(), command);
    }

    @Override
    public void publish(Membership membership) {
        Instant validUntil = membership.validUntil();
        if (validUntil == null) {
            return;
        }
        var event = MembershipMessageMapper.toEvent(membership, validUntil, UUID.randomUUID());
        outbox.add(EVENTS, event.getMembershipId(), event);
    }

    @Override
    public void notify(MembershipNotice notice, Membership membership, String planName) {
        // Bildirimi olan üyelik başlamıştır (MembershipNotice.of): dönem sonu var.
        Instant validUntil = Objects.requireNonNull(membership.validUntil(), "validUntil");
        var event = MembershipMessageMapper.toNotice(notice, membership, planName, validUntil, UUID.randomUUID());
        outbox.add(NOTICES, event.getMembershipId(), event);
    }
}
