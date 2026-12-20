package com.reservation.booking.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * booking'in Quartz işleri (ADR-0044). Süre aşımı işi kalıcı ve tetiksiz tanımlanır; tetiklerini rezervasyonlar kurar
 * ({@code QuartzBookingExpiries}). Sağlayıcı doldurma işi (ADR-0057) tekrarlayan.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail bookingExpiry() {
        return ScheduledJobs.onDemandJob(BookingExpiryJob.class, BookingExpiryJob.KEY);
    }

    @Bean
    JobDetail providerBackfill() {
        return ScheduledJobs.recurringJob(ProviderBackfillJob.class, ProviderBackfillJob.NAME);
    }

    @Bean
    Trigger providerBackfillTrigger(
            @Qualifier("providerBackfill") JobDetail job,
            @Value("${booking.provider-backfill.interval:1h}") Duration interval) {
        return ScheduledJobs.every(job, interval);
    }
}
