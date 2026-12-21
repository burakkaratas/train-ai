package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

/** OpenTelemetry SDK'nın kurulumu (ADR-0061): Boot'un bean'i bizim sağlayıcıyı ve yayılımı kullanır. */
class ReservationTracingAutoConfigurationTest {

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    OpenTelemetrySdkAutoConfiguration.class, ReservationTracingAutoConfiguration.class))
            .withPropertyValues("spring.application.name=inventory-service");

    /** Span, Boot'un kaynak öznitelikleriyle ve bizim işlemcilerimizle üretilir; ek bir SpanProcessor bean'i de bağlanır. */
    @Test
    void spansCarryTheServiceNameAndReachEveryProcessor() {
        InMemorySpanExporter exporter = InMemorySpanExporter.create();
        context.withBean(SpanProcessor.class, () -> SimpleSpanProcessor.create(exporter))
                .withPropertyValues("management.tracing.sampling.probability=1.0")
                .run(started -> {
                    assertThat(started).hasSingleBean(SdkTracerProvider.class).hasSingleBean(ContextPropagators.class);
                    Span span = started.getBean(OpenTelemetry.class)
                            .getTracer("test")
                            .spanBuilder("work")
                            .startSpan();
                    span.end();
                    assertThat(exporter.getFinishedSpanItems())
                            .singleElement()
                            .extracting(SpanData::getResource)
                            .extracting(
                                    resource -> resource.getAttributes().asMap().values())
                            .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.COLLECTION)
                            .contains("inventory-service");
                });
    }

    /** İzin adresi: kendi ayarı, yoksa ortak OTLP adresi + /v1/traces, ikisi de yoksa exporter yok. */
    @Test
    void theTracesEndpointFallsBackToTheCommonOtlpEndpoint() {
        assertThat(ReservationTracingAutoConfiguration.tracesEndpoint(new MockEnvironment()))
                .isNull();
        assertThat(ReservationTracingAutoConfiguration.tracesEndpoint(
                        new MockEnvironment().withProperty("management.opentelemetry.otlp.endpoint", "http://c:4318")))
                .isEqualTo("http://c:4318/v1/traces");
        assertThat(ReservationTracingAutoConfiguration.tracesEndpoint(
                        new MockEnvironment().withProperty("management.opentelemetry.otlp.endpoint", "http://c:4318/")))
                .isEqualTo("http://c:4318/v1/traces");
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "test",
                        Map.of(
                                "management.opentelemetry.otlp.endpoint", "http://c:4318",
                                "management.opentelemetry.tracing.export.otlp.endpoint", "http://t:4318/v1/traces")));
        assertThat(ReservationTracingAutoConfiguration.tracesEndpoint(environment))
                .isEqualTo("http://t:4318/v1/traces");
    }

    /** Boş verilen adres yok sayılır (Helm'in boş bıraktığı ortam değişkeni): izin boşsa ortağa, ikisi boşsa yok. */
    @Test
    void aBlankEndpointIsIgnored() {
        assertThat(ReservationTracingAutoConfiguration.tracesEndpoint(new MockEnvironment()
                        .withProperty("management.opentelemetry.tracing.export.otlp.endpoint", " ")
                        .withProperty("management.opentelemetry.otlp.endpoint", "http://c:4318")))
                .isEqualTo("http://c:4318/v1/traces");
        assertThat(ReservationTracingAutoConfiguration.tracesEndpoint(
                        new MockEnvironment().withProperty("management.opentelemetry.otlp.endpoint", "")))
                .isNull();
    }

    /** management.opentelemetry.enabled=false: Boot SDK'yı kurmaz, biz de kurmayız; OpenTelemetry.noop gibi davranır. */
    @Test
    void disabledOpenTelemetryLeavesNoTracerProvider() {
        context.withPropertyValues("management.opentelemetry.enabled=false")
                .run(started -> assertThat(started).doesNotHaveBean(SdkTracerProvider.class));
    }
}
