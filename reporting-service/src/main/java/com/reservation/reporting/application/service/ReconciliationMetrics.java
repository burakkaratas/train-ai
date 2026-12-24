package com.reservation.reporting.application.service;

import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.Reconciliation;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Mutabakatın metrikleri (ADR-0087):
 *
 * <ul>
 *   <li>{@code reservation.reporting.reconciliation.mismatches{reporting.source}}: son karşılaştırmada uyuşmayan grup
 *       sayısı (durum × para birimi). Gözlemlenen ölçer; kaynak hiç karşılaştırılmadıysa nokta yok. Alarm sıfırdan
 *       büyükken çalar.
 *   <li>{@code reservation.reporting.reconciliations{reporting.source, reconciliation.outcome}}: karşılaştırma
 *       sayacı; sonuç {@code match}, {@code mismatch} ya da {@code unavailable} (sahibe ulaşılamadı).
 * </ul>
 *
 * Gün ve fark öznitelik değil: gün sınırsız bir küme, fark log satırında.
 */
@Component
class ReconciliationMetrics {

    static final String MISMATCHES = "reservation.reporting.reconciliation.mismatches";
    static final String RECONCILIATIONS = "reservation.reporting.reconciliations";
    static final AttributeKey<String> SOURCE = IngestMetrics.SOURCE;
    static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("reconciliation.outcome");

    private final LongCounter outcomes;
    private final Map<ChangeSource, AtomicLong> mismatchesBySource = new EnumMap<>(ChangeSource.class);

    ReconciliationMetrics(OpenTelemetry openTelemetry) {
        Meter meter = openTelemetry.getMeter(ReconciliationMetrics.class.getPackageName());
        this.outcomes = meter.counterBuilder(RECONCILIATIONS)
                .setDescription("Okuma modelinin günlük mutabakatları: uyuşan, uyuşmayan, sahibe ulaşılamayan")
                .setUnit("{reconciliation}")
                .build();
        meter.gaugeBuilder(MISMATCHES)
                .ofLongs()
                .setDescription("Son mutabakatta uyuşmayan durum ve para birimi grupları")
                .setUnit("{group}")
                .buildWithCallback(measurement -> {
                    synchronized (mismatchesBySource) {
                        mismatchesBySource.forEach((source, count) -> measurement.record(count.get(), source(source)));
                    }
                });
    }

    void reconciled(Reconciliation result) {
        synchronized (mismatchesBySource) {
            mismatchesBySource
                    .computeIfAbsent(result.source(), _ -> new AtomicLong())
                    .set(result.differences().size());
        }
        count(result.source(), result.matches() ? "match" : "mismatch");
    }

    void unavailable(ChangeSource source) {
        count(source, "unavailable");
    }

    private void count(ChangeSource source, String outcome) {
        outcomes.add(1, source(source).toBuilder().put(OUTCOME, outcome).build());
    }

    private static Attributes source(ChangeSource source) {
        return Attributes.of(SOURCE, source.name().toLowerCase(Locale.ROOT));
    }
}
