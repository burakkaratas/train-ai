package com.reservation.platform.tracing;

import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;

/**
 * Hiçbir şey yapmayan ama var olan işlemci (ADR-0061). OpenTelemetry SDK'sı işlemcisi olmayan bir sağlayıcıyı noop
 * tracer'a çevirir ({@code SdkTracerProvider.tracerBuilder}: {@code hasNoSpanProcessor}); o zaman her span geçersiz
 * kimlikle açılır, hata yanıtındaki {@code traceId} ve logdaki {@code trace.id} kaybolur. Exporter'ı olmayan ortamda
 * (adres yok: testler, adres verilmemiş bir kurulum) bu işlemci sağlayıcıyı gerçek tutar: span'ler kimlik alır,
 * dışarı gitmez. SDK'nın kendi {@code NoopSpanProcessor}'ı işe yaramaz; sağlayıcı tam onu arar.
 */
final class TraceIdOnlySpanProcessor implements SpanProcessor {

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
        // Span'in kimliği yeter.
    }

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        // Dışarı gitmez.
    }

    @Override
    public boolean isEndRequired() {
        return false;
    }
}
