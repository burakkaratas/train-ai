package com.reservation.membership.adapter.in.scheduling;

import com.reservation.membership.application.port.in.AccountDeletions;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** İstenmiş hesap silmeler (ADR-0108). Aralık {@code membership.account-deletion.interval}; her turda tek kopyada. */
@DisallowConcurrentExecution
public class AccountDeletionJob implements Job {

    static final String NAME = "account-deletion";

    private static final Logger LOG = LoggerFactory.getLogger(AccountDeletionJob.class);

    private final AccountDeletions deletions;

    public AccountDeletionJob(AccountDeletions deletions) {
        this.deletions = deletions;
    }

    @Override
    public void execute(JobExecutionContext context) {
        process();
    }

    void process() {
        int completed = deletions.processDue();
        if (completed > 0) {
            LogEvents.event(LOG.atInfo(), "account.deletion", EventOutcome.SUCCESS)
                    .addKeyValue("processed", completed)
                    .log("Accounts deleted");
        }
    }
}
