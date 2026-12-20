package com.reservation.platform.tracing;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextStorage;
import io.opentelemetry.context.Scope;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * İz kimliğini loga taşır (ADR-0018, ADR-0061): bir span bağlama girince ({@code Span.makeCurrent()}, enstrümantasyonun
 * her sunucu, istemci ve iş span'i) {@code trace.id} ve {@code span.id} MDC'ye yazılır, kapsam kapanınca önceki değer
 * geri gelir. Boot'un yapılandırılmış log biçimi MDC'yi satıra olduğu gibi koyar; ECS adları doğrudan kullanıldığı için
 * yeniden adlandırma gerekmez.
 *
 * <p>OpenTelemetry'nin {@code ContextStorage}'ı sarılır ({@link TraceMdcContextStorageInstaller}, {@code ContextStorage.addWrapper}): her
 * thread'de, her kapsamda tek nokta. Alternatif olan Logback appender sarmalayıcısı ({@code opentelemetry-logback-mdc})
 * Boot'un varsayılan Logback yapılandırmasını kopyalamayı gerektirirdi.
 */
final class TraceMdcContextStorage implements ContextStorage {

    static final String TRACE_ID = "trace.id";
    static final String SPAN_ID = "span.id";

    private final ContextStorage delegate;

    TraceMdcContextStorage(ContextStorage delegate) {
        this.delegate = delegate;
    }

    @Override
    public Scope attach(Context toAttach) {
        Scope scope = delegate.attach(toAttach);
        String previousTraceId = MDC.get(TRACE_ID);
        String previousSpanId = MDC.get(SPAN_ID);
        SpanContext span = Span.fromContext(toAttach).getSpanContext();
        if (span.isValid()) {
            MDC.put(TRACE_ID, span.getTraceId());
            MDC.put(SPAN_ID, span.getSpanId());
        } else {
            MDC.remove(TRACE_ID);
            MDC.remove(SPAN_ID);
        }
        return () -> {
            restore(TRACE_ID, previousTraceId);
            restore(SPAN_ID, previousSpanId);
            scope.close();
        };
    }

    @Override
    public @Nullable Context current() {
        return delegate.current();
    }

    private static void restore(String key, @Nullable String value) {
        if (value == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, value);
        }
    }
}
