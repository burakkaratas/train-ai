package com.reservation.payment.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** payment'ın Quartz işleri (ADR-0044). */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail stalePayment() {
        return ScheduledJobs.recurringJob(StalePaymentJob.class, StalePaymentJob.NAME);
    }

    @Bean
    Trigger stalePaymentTrigger(
            @Qualifier("stalePayment") JobDetail job,
            @Value("${payment.pending.check-interval:1m}") Duration interval) {
        return ScheduledJobs.every(job, interval);
    }
}
