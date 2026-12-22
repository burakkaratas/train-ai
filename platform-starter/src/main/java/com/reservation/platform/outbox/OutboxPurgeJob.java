package com.reservation.platform.outbox;

import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.time.Duration;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Gönderilmiş outbox satırlarının temizliği (ADR-0075): saklama süresi dolanlar partiler hâlinde silinir; tek bir büyük
 * {@code delete} tabloyu uzun süre kilitler ve WAL'ı şişirirdi. Kenara konan satırlar ({@code failed_at}) silinmez:
 * gönderilemeyen olay elle bakılana kadar durur.
 */
@DisallowConcurrentExecution
public final class OutboxPurgeJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    public static final String NAME = "outbox-purge";

    static final int BATCH = 1000;

    private static final Logger LOG = LoggerFactory.getLogger(OutboxPurgeJob.class);

    private final JdbcClient jdbc;
    private final Duration retention;

    public OutboxPurgeJob(JdbcClient jdbc, OutboxProperties properties) {
        this.jdbc = jdbc;
        this.retention = properties.retention();
    }

    @Override
    public void execute(JobExecutionContext context) {
        int purged = purge();
        if (purged > 0) {
            LogEvents.event(LOG.atInfo(), "outbox.purge", EventOutcome.SUCCESS)
                    .addKeyValue("purged", purged)
                    .log("Sent outbox events purged");
        }
    }

    /** Saklama süresi dolan gönderilmiş satırları siler; silinen sayı. */
    public int purge() {
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.sql("""
                            delete from outbox_event
                             where id in (select id from outbox_event
                                           where sent_at <= now() - make_interval(secs => :seconds)
                                           order by sent_at
                                           limit :batch)""")
                    .param("seconds", retention.toSeconds())
                    .param("batch", BATCH)
                    .update();
            total += deleted;
        } while (deleted == BATCH);
        return total;
    }
}
