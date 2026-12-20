package com.reservation.booking.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** İş yalnızca use case'i çağırır; ne doldurulduğu {@code ProviderBackfillServiceTest}'te, uçtan uca {@code ProviderBackfillIT}'te. */
class ProviderBackfillJobTest {

    @Test
    void eachRunFillsOnce() {
        AtomicInteger runs = new AtomicInteger();
        ProviderBackfillJob job = new ProviderBackfillJob(() -> {
            runs.incrementAndGet();
            return runs.get() == 1 ? 3 : 0;
        });

        job.fill();
        job.fill();

        assertThat(runs).hasValue(2);
    }
}
