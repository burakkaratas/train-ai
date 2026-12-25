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
 * <p><b>Geçiş (genişlet, daralt).</b> Önceki sürüm her rezervasyona bir tetik kuruyordu; işi ({@code booking-expiry},
 * {@link BookingExpiryJob}) bu sürümde kalır. Kalan tetikler ve geçiş sırasında eski kopyaların kurduğu tetikler
 * çalışır, rezervasyonu aynı kuralla kapatır. İşin tanımı silinseydi eski kopyalar tetik kuramaz, rezervasyon açamazdı.
 * Sonraki sürüm işi, sınıfı ve kalan tetikleri bir göçle siler (#77). Sağlayıcı doldurma işi (ADR-0057) step-08.2'de
 * kalktı; kalıcı tanımını V6 siler.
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

    /** Geçiş: önceki sürümün rezervasyon başına tetiklerinin işi. */
    @Bean
    JobDetail bookingExpiry() {
        return ScheduledJobs.onDemandJob(BookingExpiryJob.class, BookingExpiryJob.KEY);
    }
}
