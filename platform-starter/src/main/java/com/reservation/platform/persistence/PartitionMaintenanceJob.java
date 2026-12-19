package com.reservation.platform.persistence;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;

/**
 * Aylık partition'ların günlük bakımı (ADR-0052): eksik ayları açar ({@link MonthlyPartitions}). Uygulama açılırken de
 * çalışır ({@link PlatformMigrations}); iş, aylarca kapanmadan çalışan kopyanın ileriki aylarını hazırlar. Cluster'da
 * her turda tek kopyada (ADR-0044).
 */
@DisallowConcurrentExecution
public final class PartitionMaintenanceJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    public static final String NAME = "partition-maintenance";

    private final MonthlyPartitions partitions;

    public PartitionMaintenanceJob(MonthlyPartitions partitions) {
        this.partitions = partitions;
    }

    @Override
    public void execute(JobExecutionContext context) {
        partitions.ensure();
    }
}
