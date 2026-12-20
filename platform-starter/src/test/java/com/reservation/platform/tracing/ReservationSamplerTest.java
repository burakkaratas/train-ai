package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.samplers.SamplingDecision;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Örnekleme kararı (ADR-0061): ebeveyne göre oran, yoklama ve kökte kalan sorgu iz değil. */
class ReservationSamplerTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";
    private static final Attributes QUERY = Attributes.of(
            AttributeKey.stringKey("db.system.name"), "postgresql",
            AttributeKey.stringKey("db.query.text"), "select ?");

    private final ReservationSampler sampler = new ReservationSampler(1.0, "/actuator");

    @Test
    void aRootRequestIsSampledByTheRatio() {
        assertThat(decide(Context.root(), SpanKind.SERVER, path("/api/v1/events")))
                .isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
        assertThat(new ReservationSampler(0.0, "/actuator")
                        .shouldSample(
                                Context.root(), TRACE_ID, "GET", SpanKind.SERVER, path("/api/v1/events"), List.of())
                        .getDecision())
                .isEqualTo(SamplingDecision.DROP);
    }

    /** Yoklama kökte düşer; actuator'a benzeyen ama o olmayan yol düşmez. */
    @Test
    void aProbeIsNotTraced() {
        assertThat(decide(Context.root(), SpanKind.SERVER, path("/actuator/health/readiness")))
                .isEqualTo(SamplingDecision.DROP);
        assertThat(decide(Context.root(), SpanKind.SERVER, path("/actuator"))).isEqualTo(SamplingDecision.DROP);
        assertThat(decide(Context.root(), SpanKind.SERVER, path("/actuatorx")))
                .isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
    }

    /** Yoklamanın çocukları (sağlık denetiminin sorgusu) ebeveynin kararını izler: hiçbiri dışarı gitmez. */
    @Test
    void theChildrenOfAProbeFollowTheProbe() {
        assertThat(decide(parent(TraceFlags.getDefault()), SpanKind.CLIENT, QUERY))
                .isEqualTo(SamplingDecision.DROP);
    }

    /** Bir işin içinde olmayan sorgu (Quartz'ın tetik sorgusu, havuzun sağlık sorgusu) tek span'lik iz olmaz. */
    @Test
    void aQueryWithoutAParentIsNotTraced() {
        assertThat(decide(Context.root(), SpanKind.CLIENT, QUERY)).isEqualTo(SamplingDecision.DROP);
        assertThat(decide(parent(TraceFlags.getSampled()), SpanKind.CLIENT, QUERY))
                .isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
    }

    /** Kökteki iş (Quartz) ve kökteki HTTP çağrısı (ısınma) izdir. */
    @Test
    void aRootJobIsTraced() {
        assertThat(decide(Context.root(), SpanKind.INTERNAL, Attributes.empty()))
                .isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
        assertThat(decide(Context.root(), SpanKind.CLIENT, Attributes.of(AttributeKey.stringKey("url.full"), "x")))
                .isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
    }

    /** Ebeveyne göre: çağıran örneklemediyse oran 1.0 olsa da servis örneklemez, örneklediyse oran 0 olsa da örnekler. */
    @Test
    void theParentDecides() {
        assertThat(decide(parent(TraceFlags.getDefault()), SpanKind.SERVER, path("/api/v1/events")))
                .isEqualTo(SamplingDecision.DROP);
        assertThat(new ReservationSampler(0.0, "/actuator")
                        .shouldSample(
                                parent(TraceFlags.getSampled()),
                                TRACE_ID,
                                "GET",
                                SpanKind.SERVER,
                                path("/api/v1/events"),
                                List.of())
                        .getDecision())
                .isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
    }

    private SamplingDecision decide(Context parent, SpanKind kind, Attributes attributes) {
        SamplingResult result = sampler.shouldSample(parent, TRACE_ID, "span", kind, attributes, List.of());
        return result.getDecision();
    }

    private static Attributes path(String path) {
        return Attributes.of(ReservationSampler.URL_PATH, path);
    }

    private static Context parent(TraceFlags flags) {
        return Context.root()
                .with(Span.wrap(SpanContext.createFromRemoteParent(TRACE_ID, SPAN_ID, flags, TraceState.getDefault())));
    }
}
