package com.reservation.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Başkasının açtığı histograma kova önerisi (ADR-0073). */
class HistogramBucketAdviceTest {

    private final InMemoryMetricReader reader = InMemoryMetricReader.create();
    private final OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    private final OpenTelemetry advised =
            HistogramBucketAdvice.withBuckets(sdk, HistogramBucketAdvice.CONNECTION_SECONDS);

    @Test
    void aHistogramGetsTheAdvisedBuckets() {
        meter().histogramBuilder("db.client.connection.wait_time")
                .setUnit("s")
                .build()
                .record(0.003);

        assertThat(metric("db.client.connection.wait_time").getHistogramData().getPoints())
                .singleElement()
                .satisfies(point -> {
                    assertThat(point.getBoundaries()).isEqualTo(HistogramBucketAdvice.CONNECTION_SECONDS);
                    // 0,003 s dördüncü kovada (0,0025 - 0,005], varsayılan kovalarda ilk kovada olurdu (0 - 5].
                    assertThat(point.getCounts().get(3)).isEqualTo(1L);
                });
    }

    @Test
    void theInstrumentationsOwnAdviceWins() {
        meter().histogramBuilder("own")
                .setExplicitBucketBoundariesAdvice(List.of(1.0, 2.0))
                .build()
                .record(1.5);

        assertThat(metric("own").getHistogramData().getPoints())
                .singleElement()
                .satisfies(point -> assertThat(point.getBoundaries()).containsExactly(1.0, 2.0));
    }

    @Test
    void otherInstrumentsAndTheRestPassThrough() {
        meter().counterBuilder("db.client.connection.timeouts").build().add(2);
        meter().upDownCounterBuilder("db.client.connection.count").build().add(3);
        meter().gaugeBuilder("db.client.connection.max").ofLongs().buildWithCallback(gauge -> gauge.record(10));
        var pending = meter().upDownCounterBuilder("db.client.connection.pending_requests")
                .buildObserver();
        meter().batchCallback(() -> pending.record(4), pending);

        assertThat(metric("db.client.connection.timeouts").getLongSumData().getPoints())
                .singleElement()
                .satisfies(point -> assertThat(point.getValue()).isEqualTo(2L));
        assertThat(metric("db.client.connection.count").getLongSumData().getPoints())
                .singleElement()
                .satisfies(point -> assertThat(point.getValue()).isEqualTo(3L));
        assertThat(metric("db.client.connection.max").getLongGaugeData().getPoints())
                .singleElement()
                .satisfies(point -> assertThat(point.getValue()).isEqualTo(10L));
        assertThat(metric("db.client.connection.pending_requests")
                        .getLongSumData()
                        .getPoints())
                .singleElement()
                .satisfies(point -> assertThat(point.getValue()).isEqualTo(4L));
        assertThat(advised.getTracerProvider()).isSameAs(sdk.getTracerProvider());
        assertThat(advised.getPropagators()).isSameAs(sdk.getPropagators());
        assertThat(advised.getLogsBridge()).isSameAs(sdk.getLogsBridge());
    }

    private Meter meter() {
        return advised.getMeterProvider()
                .meterBuilder("io.opentelemetry.hikaricp-3.0")
                .setInstrumentationVersion("test")
                .setSchemaUrl("https://opentelemetry.io/schemas/1.37.0")
                .build();
    }

    private MetricData metric(String name) {
        return reader.collectAllMetrics().stream()
                .filter(data -> data.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
