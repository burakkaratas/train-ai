package com.reservation.payment.adapter.in.scheduling;

import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import com.reservation.payment.application.port.in.PaymentCommands;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Takılı ödemeleri kapatır (ADR-0044, ADR-0047): {@code PENDING} kalmış eski ödemenin sonucunu sağlayıcıya sorar.
 * Aralık {@code payment.pending.check-interval} (varsayılan bir dakika); cluster'da her turda tek kopyada.
 *
 * <p>Sağlayıcıya ulaşılamazsa tur yarıda kalır; kalan ödemeler sonraki turda. Kapatma tekrarlanabilir: koşullu
 * güncelleme kapanmış ödemeye dokunmaz.
 */
@DisallowConcurrentExecution
public class StalePaymentJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    static final String NAME = "stale-payment";

    private static final Logger LOG = LoggerFactory.getLogger(StalePaymentJob.class);

    private final PaymentCommands commands;

    public StalePaymentJob(PaymentCommands commands) {
        this.commands = commands;
    }

    @Override
    public void execute(JobExecutionContext context) {
        settle();
    }

    void settle() {
        int settled = commands.settleStalePayments();
        if (settled > 0) {
            LogEvents.event(LOG.atInfo(), "payment.settle-stale", EventOutcome.SUCCESS)
                    .addKeyValue("settled", settled)
                    .log("Stale payments settled");
        }
    }
}
