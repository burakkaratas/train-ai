package com.reservation.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Önbelleğin isabet, kaçırma ve boyutu, önbelleğin kendi sayaçlarından (ADR-0062, ADR-0027). */
class CacheMetricsTest {

    @Test
    void hitsMissesAndSizeAreObserved() {
        InMemoryMetricReader reader = InMemoryMetricReader.create();
        OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
                .setMeterProvider(
                        SdkMeterProvider.builder().registerMetricReader(reader).build())
                .build();
        Cache<String, String> cache = Caffeine.newBuilder().recordStats().build();
        try (CacheMetrics _ = CacheMetrics.observe(openTelemetry, "error-messages", cache)) {
            var _ = cache.get("a", key -> "1");
            var _ = cache.getIfPresent("a");
            var _ = cache.getIfPresent("a");
            var _ = cache.getIfPresent("missing");

            Collection<MetricData> metrics = reader.collectAllMetrics();
            Map<String, Long> requests = metric(metrics, CacheMetrics.REQUESTS).getLongSumData().getPoints().stream()
                    .collect(Collectors.toMap(
                            point -> point.getAttributes().get(AttributeKey.stringKey("cache.result")),
                            LongPointData::getValue));
            assertThat(requests).containsExactlyInAnyOrderEntriesOf(Map.of("hit", 2L, "miss", 2L));
            assertThat(metric(metrics, CacheMetrics.SIZE).getLongGaugeData().getPoints())
                    .singleElement()
                    .satisfies(point -> {
                        assertThat(point.getValue()).isEqualTo(1);
                        assertThat(point.getAttributes().get(AttributeKey.stringKey("cache.name")))
                                .isEqualTo("error-messages");
                    });
        }
    }

    private static MetricData metric(Collection<MetricData> metrics, String name) {
        return metrics.stream()
                .filter(data -> data.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
