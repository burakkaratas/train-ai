package com.reservation.platform.retention;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;

/**
 * {@link RetentionPurge}'ün günlük turu, cluster'da tek kopyada (ADR-0044). Silme kapalıyken de kayıtlı: kapatılan işin
 * tetiği Quartz'ın tablosunda kalır, kararı her turda ayar verir.
 */
@DisallowConcurrentExecution
public final class RetentionPurgeJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    public static final String NAME = "retention-purge";

    private final RetentionPurge retention;

    public RetentionPurgeJob(RetentionPurge retention) {
        this.retention = retention;
    }

    @Override
    public void execute(JobExecutionContext context) {
        retention.purge();
    }
}
