package com.reservation.platform.test;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * {@link AbstractTracingIT}'in izleri bellekte toplanır (ADR-0061). Span bitince hemen yazılır ({@link SimpleSpanProcessor}):
 * test, OTLP exporter'ının toplu gönderimini (birkaç saniyelik gecikme) beklemez. Collector'a giden yol aynı
 * {@code SdkTracerProvider}'dan geçer; değişen yalnızca span'in yazıldığı yer.
 *
 * <p>Exporter bir bean değildir; işlemci bean'dir: platform her {@code SpanProcessor} bean'ini sağlayıcıya ekler, exporter'ı kendi
 * toplu işlemcisine sarar (ReservationTracingAutoConfiguration).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TracingTestConfiguration {

    /** Bellekteki span'ler. */
    public static final class RecordedSpans {

        private final InMemorySpanExporter exporter = InMemorySpanExporter.create();

        public List<SpanData> finished() {
            return exporter.getFinishedSpanItems();
        }

        public void reset() {
            exporter.reset();
        }
    }

    @Bean
    RecordedSpans recordedSpans() {
        return new RecordedSpans();
    }

    @Bean
    SpanProcessor recordingSpanProcessor(RecordedSpans spans) {
        return SimpleSpanProcessor.create(spans.exporter);
    }
}
