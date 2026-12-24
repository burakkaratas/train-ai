package com.reservation.reporting.application.service;

import com.reservation.reporting.domain.ChangeSource;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Okuma modelinin tazeliği (ADR-0087): {@code reservation.reporting.ingest.delay{reporting.source}}, olay başına
 * uçtan uca gecikme (ClickHouse'a yazıldığı an − olayın anı), saniye. Yazma anında ölçülür: olay yokken nokta da yok,
 * boşta alarm çalmaz; takılan tüketiciyi Kafka geriliği yakalar ({@code reservation.kafka.consumer.lag}, platform).
 * Kovalar 100 ms'den 10 dakikaya: alarm eşikleri (60 s, 300 s) kova sınırında.
 */
@Component
class IngestMetrics {

    static final String DELAY = "reservation.reporting.ingest.delay";
    static final AttributeKey<String> SOURCE = AttributeKey.stringKey("reporting.source");
    static final List<Double> BUCKETS = List.of(0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0, 60.0, 120.0, 300.0, 600.0);

    private final DoubleHistogram delays;
    private final Clock clock;
    private final Map<ChangeSource, Attributes> attributes = new EnumMap<>(ChangeSource.class);

    IngestMetrics(OpenTelemetry openTelemetry, Clock clock) {
        this.delays = openTelemetry
                .getMeter(IngestMetrics.class.getPackageName())
                .histogramBuilder(DELAY)
                .setDescription("Olayın anından okuma modeline yazılmasına kadar geçen süre")
                .setUnit("s")
                .setExplicitBucketBoundariesAdvice(BUCKETS)
                .build();
        this.clock = clock;
        for (ChangeSource source : ChangeSource.values()) {
            attributes.put(source, Attributes.of(SOURCE, source.name().toLowerCase(Locale.ROOT)));
        }
    }

    /** Partinin olaylarının gecikmesi; saati geride olan üreticinin "gelecekteki" olayı sıfır sayılır. */
    void written(ChangeSource source, List<Instant> occurredAt) {
        Instant now = clock.instant();
        Attributes of = attributes.get(source);
        for (Instant moment : occurredAt) {
            Duration elapsed = Duration.between(moment, now);
            delays.record(elapsed.isNegative() ? 0 : elapsed.toNanos() / 1e9, of);
        }
    }
}
