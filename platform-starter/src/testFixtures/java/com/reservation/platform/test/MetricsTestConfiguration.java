package com.reservation.platform.test;

import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.Collection;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * {@link AbstractMetricsIT}'in metrikleri bellekte toplanır (ADR-0062): okuyucu her {@link RecordedMetrics#collect()} çağrısında SDK'dan
 * o anki noktaları alır, OTLP exporter'ının aralığı beklenmez. Collector'a giden yol aynı {@code SdkMeterProvider}'dan
 * geçer; platform her {@link MetricReader} bean'ini sağlayıcıya ekler.
 */
@TestConfiguration(proxyBeanMethods = false)
public class MetricsTestConfiguration {

    /** Bellekteki metrikler. */
    public static final class RecordedMetrics {

        private final InMemoryMetricReader reader = InMemoryMetricReader.create();

        public Collection<MetricData> collect() {
            return reader.collectAllMetrics();
        }
    }

    @Bean
    RecordedMetrics recordedMetrics() {
        return new RecordedMetrics();
    }

    @Bean
    MetricReader recordingMetricReader(RecordedMetrics metrics) {
        return metrics.reader;
    }
}
