package com.reservation.booking.adapter.in.scheduling;

import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import com.reservation.booking.application.port.in.ProviderBackfill;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sağlayıcısı yazılmamış eski rezervasyonları doldurur (ADR-0057). Aralık {@code booking.provider-backfill.interval}
 * (varsayılan bir saat); cluster'da her turda tek kopyada. Her tur tabloyu bir kez tarar (indeks yok, V5); iş, sütun
 * {@code NOT NULL} olduğunda (daraltma) kaldırılır.
 */
@DisallowConcurrentExecution
public class ProviderBackfillJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    static final String NAME = "provider-backfill";

    private static final Logger LOG = LoggerFactory.getLogger(ProviderBackfillJob.class);

    private final ProviderBackfill backfill;

    public ProviderBackfillJob(ProviderBackfill backfill) {
        this.backfill = backfill;
    }

    @Override
    public void execute(JobExecutionContext context) {
        fill();
    }

    void fill() {
        int filled = backfill.fillProviders();
        if (filled > 0) {
            LogEvents.event(LOG.atInfo(), "booking.provider-backfill", EventOutcome.SUCCESS)
                    .addKeyValue("filled", filled)
                    .log("Provider written on old bookings");
        }
    }
}
