package com.reservation.booking.adapter.in.scheduling;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rezervasyonların süre aşımı taraması (ADR-0044, #65): her {@code booking.expiry.interval}'da süresi dolan, ödeme
 * bekleyen rezervasyonları kapatır. Kural use case'te ({@link BookingCommands#expireDue}).
 *
 * <p>Rezervasyon başına tek seferlik tetiğin yerine. Tetiği kurmak ve silmek Quartz'ın küme kilidini
 * ({@code QRTZ_LOCKS}, {@code TRIGGER_ACCESS}) alıyordu: step-11'in ölçümünde booking'in en pahalı sorgusu (54 bin
 * çağrı, ortalama 20 ms), iki kopyanın bütün rezervasyon yazmaları tek satırda sıraya giriyordu. Tarama turda bir kez
 * kilit alır, rezervasyon sayısından bağımsız.
 *
 * <p>Cluster'da her turda tek kopyada ({@code @DisallowConcurrentExecution}); kurtarmasız: yarım kalan turu sonraki tur
 * yapar.
 */
@DisallowConcurrentExecution
public class BookingExpiryScanJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    static final String NAME = "booking-expiry-scan";

    private static final Logger LOG = LoggerFactory.getLogger(BookingExpiryScanJob.class);

    private final BookingCommands commands;

    public BookingExpiryScanJob(BookingCommands commands) {
        this.commands = commands;
    }

    @Override
    public void execute(JobExecutionContext context) {
        scan();
    }

    void scan() {
        int expired = commands.expireDue();
        if (expired > 0) {
            LogEvents.event(LOG.atInfo(), "booking.expiry", EventOutcome.SUCCESS)
                    .addKeyValue("expired", expired)
                    .log("Expired bookings closed");
        }
    }
}
