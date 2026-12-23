package com.reservation.saga.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** saga'nın Quartz işi (ADR-0044): zaman aşımı, {@code reservation.saga.timeout-interval} aralıkla. */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail sagaTimeout() {
        return ScheduledJobs.recurringJob(SagaTimeoutJob.class, SagaTimeoutJob.NAME);
    }

    @Bean
    Trigger sagaTimeoutTrigger(
            @Qualifier("sagaTimeout") JobDetail timeout,
            @Value("${reservation.saga.timeout-interval:5s}") Duration interval) {
        return ScheduledJobs.every(timeout, interval);
    }
}
