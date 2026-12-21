package com.reservation.notification.adapter.in.scheduling;

import com.reservation.notification.application.port.out.ProcessedEvents;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.time.Clock;
import java.time.Duration;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;

/**
 * İşlenmiş olay kayıtlarının temizliği (ADR-0072). Kayıt yalnızca tekrar gelen olayı ayıklamak için: Kafka olayı topic'in
 * saklama süresi kadar (varsayılan 7 gün) yeniden teslim edebilir; ondan eski kayıt işe yaramaz, tablo büyümesin diye
 * silinir. Süre {@code notification.processed-event.retention} (varsayılan 8 gün: saklamadan bir gün fazla).
 *
 * <p>Quartz işi (ADR-0044): cluster'da her turda tek kopyada.
 */
@DisallowConcurrentExecution
public class ProcessedEventPurgeJob implements Job {

    static final String NAME = "processed-event-purge";

    private static final Logger LOG = LoggerFactory.getLogger(ProcessedEventPurgeJob.class);

    private final ProcessedEvents processed;
    private final Clock clock;
    private final Duration retention;

    public ProcessedEventPurgeJob(
            ProcessedEvents processed,
            Clock clock,
            @Value("${notification.processed-event.retention:8d}") Duration retention) {
        this.processed = processed;
        this.clock = clock;
        this.retention = retention;
    }

    @Override
    public void execute(JobExecutionContext context) {
        purge();
    }

    void purge() {
        int purged = processed.purgeBefore(clock.instant().minus(retention));
        if (purged > 0) {
            LogEvents.event(LOG.atInfo(), "processed-event.purge", EventOutcome.SUCCESS)
                    .addKeyValue("purged", purged)
                    .log("Processed event records purged");
        }
    }
}
