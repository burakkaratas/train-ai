package com.reservation.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** WARN ve ERROR satırları sayılır, INFO sayılmaz (ADR-0062). */
class LogEventMetricsTest {

    private static final Logger LOG = LoggerFactory.getLogger(LogEventMetricsTest.class);

    @Test
    void warnAndErrorEventsAreCountedByLevel() {
        InMemoryMetricReader reader = InMemoryMetricReader.create();
        OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
                .setMeterProvider(
                        SdkMeterProvider.builder().registerMetricReader(reader).build())
                .build();
        try (LogEventMetrics _ = LogEventMetrics.attach(openTelemetry)) {
            LOG.info("not counted");
            LOG.warn("counted once");
            LOG.error("counted twice");
            LOG.error("counted twice");

            MetricData metric = reader.collectAllMetrics().stream()
                    .filter(data -> data.getName().equals(LogEventMetrics.INSTRUMENT))
                    .findFirst()
                    .orElseThrow();
            Map<String, Long> byLevel = metric.getLongSumData().getPoints().stream()
                    .collect(Collectors.toMap(
                            point -> point.getAttributes().get(AttributeKey.stringKey("log.level")),
                            LongPointData::getValue));
            assertThat(byLevel).containsExactlyInAnyOrderEntriesOf(Map.of("WARN", 1L, "ERROR", 2L));
        }
    }
}
