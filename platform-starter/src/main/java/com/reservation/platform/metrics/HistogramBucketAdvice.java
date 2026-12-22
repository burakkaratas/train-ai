package com.reservation.platform.metrics;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.logs.LoggerProvider;
import io.opentelemetry.api.metrics.BatchCallback;
import io.opentelemetry.api.metrics.DoubleGaugeBuilder;
import io.opentelemetry.api.metrics.DoubleHistogramBuilder;
import io.opentelemetry.api.metrics.LongCounterBuilder;
import io.opentelemetry.api.metrics.LongUpDownCounterBuilder;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.metrics.MeterBuilder;
import io.opentelemetry.api.metrics.MeterProvider;
import io.opentelemetry.api.metrics.ObservableMeasurement;
import io.opentelemetry.api.trace.TracerProvider;
import io.opentelemetry.context.propagation.ContextPropagators;
import java.util.List;

/**
 * Başkasının açtığı histograma kova önerisi (ADR-0073). OpenTelemetry'nin HikariCP enstrümantasyonu bekleme, kullanım ve
 * açılış sürelerini saniyeyle yazar ama kova önermez; SDK'nın varsayılan kovaları (0, 5, 10, 25 ... 10000) milisaniye
 * içindir, bütün ölçümler ilk kovaya düşer ve p99 her serviste 4,95 s görünür (step-08.3 ölçümü). Bu sarmalayıcı,
 * enstrümantasyona verilen {@link OpenTelemetry}'nin açtığı her histograma önce öneriyi koyar; enstrümantasyon kendi
 * önerisini verirse onunki geçer.
 *
 * <p>View ile yapılmaz: platformun öznitelik süzgeci ({@code *} adlı View, {@link ReservationMetricsAutoConfiguration})
 * her araca uyar; ikinci bir View aynı araca ikinci akış açar, metrik iki kez yazılır. Öneri ise View'ın kovası yoksa
 * uygulanır.
 */
final class HistogramBucketAdvice {

    /** Bağlantı havuzunun süreleri (saniye): yarım milisaniyeden zaman aşımına ve satır kilidine (5 s) kadar. */
    static final List<Double> CONNECTION_SECONDS =
            List.of(0.0005, 0.001, 0.0025, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0);

    private HistogramBucketAdvice() {}

    /** Açtığı her histograma {@code buckets} önerisini koyan bir {@link OpenTelemetry}; geri kalanı aynı. */
    static OpenTelemetry withBuckets(OpenTelemetry delegate, List<Double> buckets) {
        List<Double> boundaries = List.copyOf(buckets);
        return new AdvisedOpenTelemetry(delegate, boundaries);
    }

    private record AdvisedOpenTelemetry(OpenTelemetry delegate, List<Double> buckets) implements OpenTelemetry {

        @Override
        public TracerProvider getTracerProvider() {
            return delegate.getTracerProvider();
        }

        @Override
        public MeterProvider getMeterProvider() {
            MeterProvider meters = delegate.getMeterProvider();
            return name -> new AdvisedMeterBuilder(meters.meterBuilder(name), buckets);
        }

        @Override
        public LoggerProvider getLogsBridge() {
            return delegate.getLogsBridge();
        }

        @Override
        public ContextPropagators getPropagators() {
            return delegate.getPropagators();
        }
    }

    private record AdvisedMeterBuilder(MeterBuilder delegate, List<Double> buckets) implements MeterBuilder {

        @Override
        public MeterBuilder setSchemaUrl(String schemaUrl) {
            return new AdvisedMeterBuilder(delegate.setSchemaUrl(schemaUrl), buckets);
        }

        @Override
        public MeterBuilder setInstrumentationVersion(String instrumentationScopeVersion) {
            return new AdvisedMeterBuilder(delegate.setInstrumentationVersion(instrumentationScopeVersion), buckets);
        }

        @Override
        public Meter build() {
            return new AdvisedMeter(delegate.build(), buckets);
        }
    }

    private record AdvisedMeter(Meter delegate, List<Double> buckets) implements Meter {

        @Override
        public DoubleHistogramBuilder histogramBuilder(String name) {
            return delegate.histogramBuilder(name).setExplicitBucketBoundariesAdvice(buckets);
        }

        @Override
        public LongCounterBuilder counterBuilder(String name) {
            return delegate.counterBuilder(name);
        }

        @Override
        public LongUpDownCounterBuilder upDownCounterBuilder(String name) {
            return delegate.upDownCounterBuilder(name);
        }

        @Override
        public DoubleGaugeBuilder gaugeBuilder(String name) {
            return delegate.gaugeBuilder(name);
        }

        @Override
        public BatchCallback batchCallback(
                Runnable callback, ObservableMeasurement observableMeasurement, ObservableMeasurement... additional) {
            return delegate.batchCallback(callback, observableMeasurement, additional);
        }
    }
}
