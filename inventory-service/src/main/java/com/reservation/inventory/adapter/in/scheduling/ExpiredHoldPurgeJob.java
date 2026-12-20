package com.reservation.inventory.adapter.in.scheduling;

import com.reservation.inventory.application.port.in.ExpiredHolds;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Süresi geçen tablo tutmalarını aralıklarla siler: aralık tutmaları (ADR-0037) ve Redis kapalıyken yazılan adet tutmaları
 * (ADR-0040). Aralık {@code inventory.hold.purge-interval} ayarıdır ({@link SchedulingConfiguration}).
 *
 * <p>Temizlik doğruluk için gerekmez: yazan işlem kesişen süresi geçmiş tutmayı zaten önce siler, okuyan göstermez. İş
 * yalnızca tablonun ve {@code resource_occupancy_no_overlap} indeksinin ölü satırlarla şişmesini önler.
 *
 * <p>Quartz işi (ADR-0044): cluster'da her turda <b>tek kopyada</b> çalışır ({@code @DisallowConcurrentExecution}: önceki
 * tur başka bir kopyada sürüyorsa yenisi beklemez, atlanmaz, sırayla). ADR-0037'de her kopyada çalışıyordu; silme koşulu
 * aynı olduğundan zararsızdı ama üç kopyada üç kez aynı sorgu demekti. Quartz her turda yeni bir örnek açar;
 * bağımlılığı Spring verir.
 */
@DisallowConcurrentExecution
public class ExpiredHoldPurgeJob implements Job {

    /** İşin adı ({@code qrtz_job_details.job_name}). */
    static final String NAME = "expired-hold-purge";

    private static final Logger LOG = LoggerFactory.getLogger(ExpiredHoldPurgeJob.class);

    private final ExpiredHolds expiredHolds;

    public ExpiredHoldPurgeJob(ExpiredHolds expiredHolds) {
        this.expiredHolds = expiredHolds;
    }

    @Override
    public void execute(JobExecutionContext context) {
        purge();
    }

    void purge() {
        int purged = expiredHolds.purge();
        if (purged > 0) {
            LogEvents.event(LOG.atInfo(), "hold.purge", EventOutcome.SUCCESS)
                    .addKeyValue("purged", purged)
                    .log("Expired range and quantity holds purged");
        }
    }
}
