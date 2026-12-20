package com.reservation.platform.idempotency;

import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Süresi geçen {@code idempotent_request} satırlarını siler (ADR-0044, ADR-0047). Platformun işi: veritabanı olan her
 * serviste kendiliğinden, {@code reservation.idempotency.purge-interval} aralığıyla (varsayılan bir saat), cluster'da
 * her turda tek kopyada.
 *
 * <p>Quartz her turda yeni bir örnek açar; bağımlılığı Spring verir (Spring Boot'un iş fabrikası, yapıcı enjeksiyonu).
 */
@DisallowConcurrentExecution
public final class IdempotentRequestPurgeJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    public static final String NAME = "idempotent-request-purge";

    private static final Logger LOG = LoggerFactory.getLogger(IdempotentRequestPurgeJob.class);

    private final IdempotentRequests requests;

    public IdempotentRequestPurgeJob(IdempotentRequests requests) {
        this.requests = requests;
    }

    @Override
    public void execute(JobExecutionContext context) {
        int purged = requests.purge();
        if (purged > 0) {
            LogEvents.event(LOG.atInfo(), "idempotent-request.purge", EventOutcome.SUCCESS)
                    .addKeyValue("purged", purged)
                    .log("Expired idempotent requests purged");
        }
    }
}
