package com.reservation.membership.adapter.in.messaging;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.membership.domain.MembershipId;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** payment'ın sonucundan use case'e (ADR-0104); sözleşme testinin kapsamadığı durumlar. */
class MembershipPaymentEventListenerTest {

    /** Nedensiz ret sabit nedenle yazılır; tanınmayan tür (şema evrimi) atlanır. */
    @Test
    void aDeclineWithoutAReasonAndAnUnknownResult() {
        MembershipProgress memberships = mock(MembershipProgress.class);
        var listener = new MembershipPaymentEventListener(memberships);
        UUID id = UUID.randomUUID();

        listener.on(event(id, MembershipPaymentEventType.DECLINED));
        listener.on(event(id, MembershipPaymentEventType.UNKNOWN));

        verify(memberships).paymentFailed(new MembershipId(id), "key", "declined");
        verifyNoMoreInteractions(memberships);
    }

    private static MembershipPaymentEvent event(UUID id, MembershipPaymentEventType type) {
        return new MembershipPaymentEvent(
                UUID.randomUUID().toString(),
                type,
                Instant.parse("2026-12-29T10:00:00Z"),
                id.toString(),
                1,
                "key",
                UUID.randomUUID().toString(),
                null,
                null,
                null,
                null);
    }
}
