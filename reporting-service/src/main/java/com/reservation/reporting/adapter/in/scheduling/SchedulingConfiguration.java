package com.reservation.reporting.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.LocalTime;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * reporting'in Quartz işi (ADR-0087): günlük mutabakat, gece 03:00 UTC (dünün olayları çoktan yazılmış, rezervasyonların
 * süresi dolmuş). Zamanlayıcı bellekte: tetik her açılışta yeniden kurulur, kopya kapalıyken kaçan tur geri gelmez
 * (yönetici günü elle karşılaştırır).
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail reportingReconciliation() {
        return ScheduledJobs.recurringJob(ReconciliationJob.class, ReconciliationJob.NAME);
    }

    @Bean
    Trigger reportingReconciliationTrigger(
            @Qualifier("reportingReconciliation") JobDetail reconciliation,
            @Value("${reporting.reconciliation.at:03:00}") LocalTime at) {
        return ScheduledJobs.dailyAt(reconciliation, at);
    }
}
