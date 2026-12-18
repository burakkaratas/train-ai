package com.reservation.inventory.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.in.ExpiredHolds;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Zamanlanmış iş yalnızca use case'i çağırır; zamanlama ayarı {@code RangeHoldApiIT}'te, cluster'da tek kopyada
 * çalışması {@code QuartzClusterIT}'te.
 */
class ExpiredHoldPurgeJobTest {

    @Test
    void theJobPurgesExpiredHolds() {
        AtomicInteger calls = new AtomicInteger();
        ExpiredHolds holds = () -> calls.incrementAndGet() == 1 ? 3 : 0;
        ExpiredHoldPurgeJob job = new ExpiredHoldPurgeJob(holds);

        job.purge();
        job.purge();

        assertThat(calls).hasValue(2);
    }
}
