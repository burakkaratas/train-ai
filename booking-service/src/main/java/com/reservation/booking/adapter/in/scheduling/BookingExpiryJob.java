package com.reservation.booking.adapter.in.scheduling;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.domain.BookingId;
import com.reservation.platform.scheduling.ScheduledJobs;
import java.util.UUID;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;

/**
 * Geçiş (#65, #77'de kalkar): önceki sürümün rezervasyon başına kurduğu tek seferlik tetiklerin işi. Süre aşımını artık
 * {@link BookingExpiryScanJob} yapar; kalan tetik çalışınca rezervasyon aynı kuralla kapanır. Kural use case'te
 * ({@link BookingCommands#expire}); iş yalnızca tetiğin taşıdığı rezervasyon kimliğini okur.
 *
 * <p>Kurtarmalı ({@code requestsRecovery}): iş çalışırken kopya ölürse öbür kopya yeniden çalıştırır. Kimlik tetiğin
 * verisinde taşınır ({@link ScheduledJobs#entityOf}); kurtarma tetiğinin adı başkadır. Aynı anda çok rezervasyonun
 * süresi dolabilir: {@code @DisallowConcurrentExecution} yok, tetikler birbirini beklemez.
 */
public class BookingExpiryJob implements Job {

    /** İşin adı; önceki sürümün tetikleri buna bağlı (qrtz_triggers.job_name, job_group). */
    static final JobKey KEY = JobKey.jobKey("booking-expiry", "booking");

    private final BookingCommands commands;

    public BookingExpiryJob(BookingCommands commands) {
        this.commands = commands;
    }

    @Override
    public void execute(JobExecutionContext context) {
        expire(ScheduledJobs.entityOf(context));
    }

    void expire(String booking) {
        commands.expire(new BookingId(UUID.fromString(booking)));
    }
}
