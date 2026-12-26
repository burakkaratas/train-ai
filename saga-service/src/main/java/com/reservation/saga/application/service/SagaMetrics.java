package com.reservation.saga.application.service;

import com.reservation.saga.domain.SagaStatus;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Saga metrikleri (ADR-0062, ADR-0076): {@code reservation.sagas{saga.outcome}} açılan ve biten saga'lar (sonuca göre),
 * {@code reservation.saga.resent{saga.step}} süresi geçip yeniden gönderilen komutlar (adıma göre).
 */
@Component
class SagaMetrics {

    static final String SAGAS = "reservation.sagas";
    static final String RESENT = "reservation.saga.resent";
    static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("saga.outcome");
    static final AttributeKey<String> STEP = AttributeKey.stringKey("saga.step");

    private final LongCounter sagaCounter;
    private final LongCounter resentCounter;

    SagaMetrics(OpenTelemetry openTelemetry) {
        var meter = openTelemetry.getMeter(SagaMetrics.class.getPackageName());
        sagaCounter = meter.counterBuilder(SAGAS)
                .setDescription("Saga'lar: açılan ve sonuca göre biten")
                .setUnit("{saga}")
                .build();
        resentCounter = meter.counterBuilder(RESENT)
                .setDescription("Süresi geçip yeniden gönderilen saga komutları")
                .setUnit("{command}")
                .build();
    }

    void started() {
        sagaCounter.add(1, Attributes.of(OUTCOME, "started"));
    }

    void cancellationStarted() {
        sagaCounter.add(1, Attributes.of(OUTCOME, "cancellation_started"));
    }

    /** Saga'nın yeni adımı bitmiş bir adımsa sonucu sayılır. */
    void reached(SagaStatus status) {
        if (!status.isActive()) {
            sagaCounter.add(1, Attributes.of(OUTCOME, name(status)));
        }
    }

    void commandResent(SagaStatus step) {
        resentCounter.add(1, Attributes.of(STEP, name(step)));
    }

    private static String name(SagaStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }
}
