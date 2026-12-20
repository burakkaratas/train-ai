package com.reservation.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

/** Metrik SDK'sının kurulumu (ADR-0062): Boot'un OpenTelemetry bean'i bizim sağlayıcıyı kullanır, öznitelik süzgeci her enstrümanda. */
class ReservationMetricsAutoConfigurationTest {

    private static final java.util.List<String> JVM_METRICS =
            java.util.List.of("jvm.memory.used", "jvm.thread.count", "jvm.cpu.count");

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    OpenTelemetrySdkAutoConfiguration.class, ReservationMetricsAutoConfiguration.class))
            .withPropertyValues("spring.application.name=inventory-service");

    /** Ölçüm Boot'un kaynağıyla ve ek okuyucuyla toplanır; kimlik taşıyan öznitelik noktadan düşer, ötekiler kalır. */
    @Test
    void pointsCarryTheServiceNameAndNoIdentifierAttribute() {
        InMemoryMetricReader reader = InMemoryMetricReader.create();
        context.withBean(MetricReader.class, () -> reader).run(started -> {
            assertThat(started).hasSingleBean(SdkMeterProvider.class).hasSingleBean(LogEventMetrics.class);
            LongCounter counter = started.getBean(OpenTelemetry.class)
                    .getMeter("test")
                    .counterBuilder("reservation.test")
                    .build();
            counter.add(
                    2,
                    Attributes.of(
                            AttributeKey.stringKey("hold.kind"), "slot",
                            AttributeKey.stringKey("booking.id"), "b-1"));

            MetricData metric = reader.collectAllMetrics().stream()
                    .filter(data -> data.getName().equals("reservation.test"))
                    .findFirst()
                    .orElseThrow();
            assertThat(metric.getResource().getAttributes().asMap().values()).contains("inventory-service");
            assertThat(metric.getLongSumData().getPoints()).singleElement().satisfies(point -> {
                assertThat(point.getValue()).isEqualTo(2);
                assertThat(point.getAttributes().asMap().keySet())
                        .extracting(AttributeKey::getKey)
                        .containsExactly("hold.kind");
            });
        });
    }

    /** JVM metrikleri her serviste, ek ayar olmadan. */
    @Test
    void jvmMetricsAreCollected() {
        InMemoryMetricReader reader = InMemoryMetricReader.create();
        context.withBean(MetricReader.class, () -> reader)
                .run(started -> assertThat(reader.collectAllMetrics())
                        .extracting(MetricData::getName)
                        .containsAll(JVM_METRICS));
    }

    /** Metriğin adresi: kendi ayarı, yoksa ortak OTLP adresi + /v1/metrics, ikisi de yoksa okuyucu yok. */
    @Test
    void theMetricsEndpointFallsBackToTheCommonOtlpEndpoint() {
        assertThat(ReservationMetricsAutoConfiguration.metricsEndpoint(new MockEnvironment()))
                .isNull();
        assertThat(ReservationMetricsAutoConfiguration.metricsEndpoint(
                        new MockEnvironment().withProperty("management.opentelemetry.otlp.endpoint", "http://c:4318")))
                .isEqualTo("http://c:4318/v1/metrics");
        assertThat(ReservationMetricsAutoConfiguration.metricsEndpoint(
                        new MockEnvironment().withProperty("management.opentelemetry.otlp.endpoint", "http://c:4318/")))
                .isEqualTo("http://c:4318/v1/metrics");
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "test",
                        Map.of(
                                "management.opentelemetry.otlp.endpoint", "http://c:4318",
                                "management.opentelemetry.metrics.export.otlp.endpoint", "http://m:4318/v1/metrics")));
        assertThat(ReservationMetricsAutoConfiguration.metricsEndpoint(environment))
                .isEqualTo("http://m:4318/v1/metrics");
    }

    /** management.opentelemetry.enabled=false: Boot SDK'yı kurmaz, biz de kurmayız. */
    @Test
    void disabledOpenTelemetryLeavesNoMeterProvider() {
        context.withPropertyValues("management.opentelemetry.enabled=false")
                .run(started -> assertThat(started).doesNotHaveBean(SdkMeterProvider.class));
    }
}
