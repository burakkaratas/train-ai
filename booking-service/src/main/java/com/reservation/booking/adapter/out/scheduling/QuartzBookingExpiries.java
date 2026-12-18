package com.reservation.booking.adapter.out.scheduling;

import com.reservation.booking.application.port.out.BookingExpiries;
import com.reservation.booking.domain.BookingId;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Instant;
import org.quartz.JobKey;
import org.quartz.ObjectAlreadyExistsException;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.stereotype.Component;

/**
 * {@link BookingExpiries} portunun Quartz gerçekleştirimi (ADR-0044). İş bir kez tanımlıdır (kalıcı, tetiksiz,
 * {@code adapter.in.scheduling}'de); her rezervasyon için bir tek seferlik tetik kurulur. Tetiğin adı rezervasyonun
 * kimliği: aynı rezervasyon ikinci kez kurulursa tetik yeni ana taşınır, ikinci bir tetik olmaz.
 *
 * <p>Tetik {@code qrtz_triggers} tablosunda durur; servis kapalıyken zamanı geçerse servis açılınca hemen çalışır
 * (misfire: hemen çalıştır). İşi sınıfıyla değil adıyla ({@link #JOB}) planlar: giden adapter gelen adapter'ı tanımaz
 * (ArchUnit).
 */
@Component
class QuartzBookingExpiries implements BookingExpiries {

    /** Süre aşımı işinin adı; {@code BookingExpiryJob.KEY} ile aynı olmalı ({@code BookingExpiryIT} sınar). */
    static final JobKey JOB = JobKey.jobKey("booking-expiry", "booking");

    /** Tetiklerin grubu; tetiğin adı rezervasyonun kimliği. */
    static final String TRIGGERS = "booking-expiry";

    private final Scheduler scheduler;

    QuartzBookingExpiries(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    static TriggerKey triggerOf(BookingId id) {
        return TriggerKey.triggerKey(id.value().toString(), TRIGGERS);
    }

    @Override
    public void schedule(BookingId id, Instant at) {
        Trigger trigger = ScheduledJobs.once(JOB, triggerOf(id), at);
        try {
            if (scheduler.rescheduleJob(trigger.getKey(), trigger) == null) {
                scheduler.scheduleJob(trigger);
            }
        } catch (ObjectAlreadyExistsException raced) {
            // Aynı rezervasyon için aynı anda iki kurma: öbürü yazdı, bu yeni ana taşır.
            reschedule(trigger);
        } catch (SchedulerException failed) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, failed);
        }
    }

    private void reschedule(Trigger trigger) {
        try {
            scheduler.rescheduleJob(trigger.getKey(), trigger);
        } catch (SchedulerException failed) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, failed);
        }
    }

    @Override
    public void cancel(BookingId id) {
        try {
            scheduler.unscheduleJob(triggerOf(id));
        } catch (SchedulerException failed) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, failed);
        }
    }
}
