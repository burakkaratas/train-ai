package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextStorage;
import io.opentelemetry.context.Scope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/**
 * İz kimliği MDC'de (ADR-0018, ADR-0061): span bağlama girince yazılır, kapsam kapanınca önceki değer geri gelir.
 * Saklayıcı doğrudan sınanır; uygulamaya takılması ({@link TraceMdcContextStorageInstaller}) her servisin
 * {@code StructuredLoggingIT}'inde görülür: log satırında {@code trace.id}.
 */
class TraceMdcContextStorageTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";
    private static final String OTHER_SPAN_ID = "b7ad6b7169203331";

    private final ContextStorage storage = new TraceMdcContextStorage(ContextStorage.defaultStorage());

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void theCurrentSpanIsInTheMdc() {
        try (Scope _ = storage.attach(Context.root().with(span(SPAN_ID)))) {
            assertThat(MDC.get("trace.id")).isEqualTo(TRACE_ID);
            assertThat(MDC.get("span.id")).isEqualTo(SPAN_ID);
            assertThat(Span.fromContext(storage.current()).getSpanContext().getSpanId())
                    .isEqualTo(SPAN_ID);
        }

        assertThat(MDC.get("trace.id")).isNull();
        assertThat(MDC.get("span.id")).isNull();
    }

    /** İç içe span: içteki kapanınca dıştaki geri gelir (istek span'i içinde istemci span'i). */
    @Test
    void theOuterSpanComesBackWhenTheInnerScopeCloses() {
        try (Scope _ = storage.attach(Context.root().with(span(SPAN_ID)))) {
            try (Scope _ = storage.attach(Context.root().with(span(OTHER_SPAN_ID)))) {
                assertThat(MDC.get("span.id")).isEqualTo(OTHER_SPAN_ID);
            }
            assertThat(MDC.get("span.id")).isEqualTo(SPAN_ID);
            assertThat(MDC.get("trace.id")).isEqualTo(TRACE_ID);
        }
    }

    /** Span'siz bağlam (arka plan işi bağlamı taşıyınca) MDC'yi temizler; bir önceki isteğin izi loga sızmaz. */
    @Test
    void aContextWithoutASpanClearsTheMdc() {
        MDC.put("trace.id", "stale");
        try (Scope _ = storage.attach(Context.root())) {
            assertThat(MDC.get("trace.id")).isNull();
        }
        assertThat(MDC.get("trace.id")).isEqualTo("stale");
    }

    /** Öteki MDC anahtarları (user.id) dokunulmaz kalır. */
    @Test
    void otherMdcKeysAreLeftAlone() {
        MDC.put("user.id", "ayse");
        try (Scope _ = storage.attach(Context.root().with(span(SPAN_ID)))) {
            assertThat(MDC.get("user.id")).isEqualTo("ayse");
        }
        assertThat(MDC.get("user.id")).isEqualTo("ayse");
    }

    private static Span span(String spanId) {
        return Span.wrap(SpanContext.create(TRACE_ID, spanId, TraceFlags.getSampled(), TraceState.getDefault()));
    }
}
