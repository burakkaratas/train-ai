package com.reservation.reporting.adapter.in.scheduling;

import com.reservation.reporting.application.port.in.Reconciliations;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;

/**
 * Dünün mutabakatı (ADR-0087): her gün {@code reporting.reconciliation.at} saatinde (UTC). Kural use case'te
 * ({@link Reconciliations#reconcileYesterday}): günün kilidini alan kopya karşılaştırır.
 */
@DisallowConcurrentExecution
public class ReconciliationJob implements Job {

    /** İşin adı. */
    static final String NAME = "reporting-reconciliation";

    private final Reconciliations reconciliations;

    public ReconciliationJob(Reconciliations reconciliations) {
        this.reconciliations = reconciliations;
    }

    @Override
    public void execute(JobExecutionContext context) {
        reconciliations.reconcileYesterday();
    }
}
