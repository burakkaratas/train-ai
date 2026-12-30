package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipState;
import java.time.Instant;
import java.util.UUID;

/** Üyelik olayından değişikliğe (ADR-0107), elle (ADR-0071). Olaydaki müşteri kimliği okunmaz. */
final class MembershipEventMapper {

    private MembershipEventMapper() {}

    static MembershipChange change(MembershipEvent event) {
        UUID membership = UUID.fromString(event.getMembershipId());
        Instant startedAt = event.getStartedAt();
        return new MembershipChange(
                membership,
                UUID.fromString(event.getProviderId()),
                UUID.fromString(event.getPlanId()),
                state(event),
                startedAt == null ? subscribedAt(membership) : startedAt,
                event.getCancelRequested(),
                event.getOccurredAt(),
                event.getVersion(),
                UUID.fromString(event.getEventId()));
    }

    /**
     * step-15.7'den önce yayınlanmış olay başlangıcı taşımaz; topic sıkıştırılmış, öyle bir olay süresiz durabilir. O zaman
     * üye olma isteğinin anı alınır, kimliğin (UUIDv7) ilk 48 bitinden: ücret çoğunlukla saniyeler sonra alındı.
     */
    static Instant subscribedAt(UUID membership) {
        if (membership.version() != 7) {
            throw new SystemException("RPT-SYS-0001", null, "membershipId", membership);
        }
        return Instant.ofEpochMilli(membership.getMostSignificantBits() >>> 16);
    }

    /** Tanınmayan durum yazılmaz, DLT'ye gider: atlansa üyeliğin son sürümü kaybolurdu. */
    private static MembershipState state(MembershipEvent event) {
        return switch (event.getStatus()) {
            case ACTIVE -> MembershipState.ACTIVE;
            case PAST_DUE -> MembershipState.PAST_DUE;
            case EXPIRED -> MembershipState.EXPIRED;
            case CANCELED -> MembershipState.CANCELED;
            case UNKNOWN -> throw EventBatch.unreadable("status", event.getStatus());
        };
    }
}
