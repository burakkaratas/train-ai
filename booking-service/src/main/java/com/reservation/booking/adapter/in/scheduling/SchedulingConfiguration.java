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
 * booking'in Quartz işleri (ADR-0044). Süre aşımı tekrarlayan bir tarama (#65): tanım ve tetik birer bean, Spring Boot
 * açılışta zamanlayıcıya yazar.
 *
 * <p><b>Geçiş (genişlet, daralt) bitti.</b> Önceki sürüm her rezervasyona bir tetik kuruyordu ({@code booking-expiry});
 * #65 işi bir sürüm tuttu ki kalan tetikler çalışsın ve eski kopyalar tetik kurabilsin, #77 sınıfı kaldırdı ve kalıcı
 * tanımıyla kalan tetikleri V10 siler (V6'nın sağlayıcı doldurma işine yaptığı gibi). Kalan tetiğin rezervasyonunu
 * tarama zaten kapatır.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail bookingExpiryScan() {
        return ScheduledJobs.recurringJob(BookingExpiryScanJob.class, BookingExpiryScanJob.NAME);
    }

    @Bean
    Trigger bookingExpiryScanTrigger(
            @Qualifier("bookingExpiryScan") JobDetail scan,
            @Value("${booking.expiry.interval:10s}") Duration interval) {
        return ScheduledJobs.every(scan, interval);
    }
}
