package com.reservation.membership.adapter.in.scheduling;

import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Vakti gelen üyelikler (ADR-0104, ADR-0106): sonucu gelmeyen ödeme komutu, ücretin süresi, yenileme hatırlatması, dönem sonu,
 * yeniden deneme. Aralık
 * {@code membership.deadlines.interval}; cluster'da her turda tek kopyada. Geç kalması avantajı uzatmaz: tüketici
 * {@code validUntil}'a kendisi bakar (ADR-0101).
 */
@DisallowConcurrentExecution
public class MembershipDeadlineJob implements Job {

    static final String NAME = "membership-deadline";

    private static final Logger LOG = LoggerFactory.getLogger(MembershipDeadlineJob.class);

    private final MembershipProgress memberships;

    public MembershipDeadlineJob(MembershipProgress memberships) {
        this.memberships = memberships;
    }

    @Override
    public void execute(JobExecutionContext context) {
        process();
    }

    void process() {
        int processed = memberships.processDue();
        if (processed > 0) {
            LogEvents.event(LOG.atInfo(), "membership.deadline", EventOutcome.SUCCESS)
                    .addKeyValue("processed", processed)
                    .log("Due memberships processed");
        }
    }
}
