package com.reservation.booking.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import org.quartz.JobDetail;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * booking'in Quartz işleri (ADR-0044). Süre aşımı işi kalıcı ve tetiksiz tanımlanır; tetiklerini rezervasyonlar kurar
 * ({@code QuartzBookingExpiries}). Sağlayıcı doldurma işi (ADR-0057) step-08.2'de kalktı; kalıcı tanımını V6 siler.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail bookingExpiry() {
        return ScheduledJobs.onDemandJob(BookingExpiryJob.class, BookingExpiryJob.KEY);
    }
}
