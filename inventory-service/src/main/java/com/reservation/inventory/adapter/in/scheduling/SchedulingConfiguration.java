package com.reservation.inventory.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * inventory'nin Quartz işleri (ADR-0044). Tanım ve tetik birer bean; Spring Boot açılışta zamanlayıcıya (servisin
 * şemasındaki {@code qrtz_*} tablolarına) yazar, aralık değiştiyse tablodakinin üstüne.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail expiredHoldPurge() {
        return ScheduledJobs.recurringJob(ExpiredHoldPurgeJob.class, ExpiredHoldPurgeJob.NAME);
    }

    @Bean
    Trigger expiredHoldPurgeTrigger(
            @Qualifier("expiredHoldPurge") JobDetail purge,
            @Value("${inventory.hold.purge-interval:5m}") Duration interval) {
        return ScheduledJobs.every(purge, interval);
    }
}
