package com.reservation.membership.adapter.in.scheduling;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.membership.application.port.in.AccountDeletions;
import org.junit.jupiter.api.Test;

class AccountDeletionJobTest {

    @Test
    void theJobProcessesTheRequestedDeletions() {
        AccountDeletions deletions = mock(AccountDeletions.class);
        when(deletions.processDue()).thenReturn(1);

        new AccountDeletionJob(deletions).process();

        verify(deletions).processDue();
    }
}
