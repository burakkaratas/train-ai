package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.instrumentation.spring.webmvc.v6_0.SpringWebMvcTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.function.RouterFunctions;

/** Gateway'in RouterFunction rotası span adına ve {@code http.route} özniteliğine geçer (ADR-0062). */
class RouterFunctionRouteFilterTest {

    private static final AttributeKey<String> HTTP_ROUTE = AttributeKey.stringKey("http.route");

    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final Filter tracing = SpringWebMvcTelemetry.create(OpenTelemetrySdk.builder()
                    .setTracerProvider(SdkTracerProvider.builder()
                            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                            .build())
                    .build())
            .createServletFilter();
    private final RouterFunctionRouteFilter filter = new RouterFunctionRouteFilter();

    @Test
    void routerFunctionPatternBecomesTheRouteAndTheSpanName() throws Exception {
        SpanData span = serve((request, response) -> {
            request.setAttribute(RouterFunctions.REQUEST_ATTRIBUTE, new Object());
            request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/bookings/**");
        });

        assertThat(span.getName()).isEqualTo("POST /api/v1/bookings/**");
        assertThat(span.getAttributes().get(HTTP_ROUTE)).isEqualTo("/api/v1/bookings/**");
    }

    /** Controller eşlemesi (RouterFunction değil): filtre dokunmaz, rota OpenTelemetry'nin kendi filtresinden gelir. */
    @Test
    void requestsOutsideARouterFunctionAreLeftToTheTracingFilter() throws Exception {
        SpanData span = serve((request, response) ->
                request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/events/{id}"));

        assertThat(span.getName()).isEqualTo("POST");
        assertThat(span.getAttributes().get(HTTP_ROUTE)).isNull();
    }

    /** İzleme filtresi -> bu filtre -> "DispatcherServlet" (eşleşmenin özniteliklerini yazan zincir sonu). */
    private SpanData serve(FilterChain dispatcher) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/v1/bookings/42");
        var response = new MockHttpServletResponse();
        tracing.doFilter(request, response, (req, res) -> filter.doFilter(req, res, dispatcher));
        assertThat(exporter.getFinishedSpanItems()).hasSize(1);
        return exporter.getFinishedSpanItems().getFirst();
    }
}
