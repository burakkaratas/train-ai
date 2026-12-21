package com.reservation.notification.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** notification'ın Quartz işleri (ADR-0044): işlenmiş olay kayıtlarının günlük temizliği. */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail processedEventPurge() {
        return ScheduledJobs.recurringJob(ProcessedEventPurgeJob.class, ProcessedEventPurgeJob.NAME);
    }

    @Bean
    Trigger processedEventPurgeTrigger(
            @Qualifier("processedEventPurge") JobDetail purge,
            @Value("${notification.processed-event.purge-interval:1d}") Duration interval) {
        return ScheduledJobs.every(purge, interval);
    }
}
