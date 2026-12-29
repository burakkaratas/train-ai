package com.reservation.membership.adapter.in.scheduling;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.membership.application.port.in.MembershipProgress;
import org.junit.jupiter.api.Test;

class MembershipDeadlineJobTest {

    @Test
    void theJobProcessesTheDueMemberships() {
        MembershipProgress memberships = mock(MembershipProgress.class);
        when(memberships.processDue()).thenReturn(2);

        new MembershipDeadlineJob(memberships).process();

        verify(memberships).processDue();
    }
}
