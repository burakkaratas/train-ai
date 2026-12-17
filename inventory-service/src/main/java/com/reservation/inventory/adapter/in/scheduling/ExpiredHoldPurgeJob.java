package com.reservation.inventory.adapter.in.scheduling;

import com.reservation.inventory.application.port.in.ExpiredHolds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Süresi geçen tablo tutmalarını aralıklarla siler: aralık tutmaları (ADR-0037) ve Redis kapalıyken yazılan adet tutmaları
 * (ADR-0040). Aralık {@code inventory.hold.purge-interval} ayarıdır.
 *
 * <p>Temizlik doğruluk için gerekmez: yazan işlem kesişen süresi geçmiş tutmayı zaten önce siler, okuyan göstermez. İş
 * yalnızca tablonun ve {@code resource_occupancy_no_overlap} indeksinin ölü satırlarla şişmesini önler. Her kopyada
 * çalışır; silme koşulu aynı olduğundan ikinci çalışan sadece 0 satır siler.
 */
@Component
class ExpiredHoldPurgeJob {

    private static final Logger LOG = LoggerFactory.getLogger(ExpiredHoldPurgeJob.class);

    private final ExpiredHolds expiredHolds;

    ExpiredHoldPurgeJob(ExpiredHolds expiredHolds) {
        this.expiredHolds = expiredHolds;
    }

    @Scheduled(
            fixedDelayString = "${inventory.hold.purge-interval:5m}",
            initialDelayString = "${inventory.hold.purge-interval:5m}")
    void purge() {
        int purged = expiredHolds.purge();
        if (purged > 0) {
            LOG.info("Süresi geçen {} tutma silindi (aralık ve adet)", purged);
        }
    }
}
