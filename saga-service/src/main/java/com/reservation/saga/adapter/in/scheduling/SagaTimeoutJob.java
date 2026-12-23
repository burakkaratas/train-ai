package com.reservation.saga.adapter.in.scheduling;

import com.reservation.saga.application.port.in.Sagas;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;

/**
 * Saga'nın zaman aşımı (ADR-0076): son tarihi geçen adımın komutu yeniden gönderilir. Komutların hepsi tekrarlanabilir;
 * katılımcı sonuçlanmış bir komutun sonucunu yeniden yayınlar. Saga vazgeçmez, bekleme her denemede iki katına çıkar.
 *
 * <p>Quartz işi (ADR-0044): cluster'da her turda tek kopyada.
 */
@DisallowConcurrentExecution
public class SagaTimeoutJob implements Job {

    static final String NAME = "saga-timeout";

    private final Sagas sagas;

    public SagaTimeoutJob(Sagas sagas) {
        this.sagas = sagas;
    }

    @Override
    public void execute(JobExecutionContext context) {
        sagas.resendOverdue();
    }
}
