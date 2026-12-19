package com.reservation.platform.error.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * Hata yanıtının gövdesi (ADR-0016): başlık katalogdan, yoksa HTTP'nin ifadesinden; traceId yalnızca bir iz varsa.
 * Uygulama içinde traceId'nin loglarla aynı olduğunu {@code ProblemDetailIT} denetler.
 */
class ProblemFactoryTest {

    private static final ClasspathErrorCatalog CATALOG = new ClasspathErrorCatalog(Locale.forLanguageTag("tr"));

    @Test
    void theTitleIsTranslatedWhenTheCatalogHasIt() {
        ProblemDetail problem = withoutTracer().create(HttpStatus.CONFLICT, "PLT-BUS-0003", List.of(), Locale.ENGLISH);

        assertThat(problem.getTitle()).isEqualTo("Conflict");
        assertThat(problem.getProperties()).containsEntry(ProblemFactory.ERROR_CODE, "PLT-BUS-0003");
    }

    /** Katalogda başlığı olmayan durum HTTP'nin İngilizce ifadesini, onu da olmayan durum yalnızca sayısını alır. */
    @Test
    void aStatusWithoutATranslatedTitleFallsBackToHttp() {
        assertThat(title(HttpStatus.TOO_MANY_REQUESTS)).isEqualTo("Too Many Requests");
        assertThat(title(HttpStatusCode.valueOf(599))).isEqualTo("599");
    }

    private static @Nullable String title(HttpStatusCode status) {
        return withoutTracer()
                .create(status, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH)
                .getTitle();
    }

    @Test
    void theTraceIdComesFromTheCurrentSpan() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");

        ProblemDetail problem = new ProblemFactory(CATALOG, provider(tracer))
                .create(HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH);

        assertThat(problem.getProperties()).containsEntry(ProblemFactory.TRACE_ID, "4bf92f3577b34da6a3ce929d0e0e4736");
    }

    /** İz yoksa (izleme kapalı ya da istek dışında) alan hiç yazılmaz, boş değerle değil. */
    @Test
    void withoutASpanOrATracerThereIsNoTraceId() {
        ProblemDetail withoutSpan = new ProblemFactory(CATALOG, provider(mock(Tracer.class)))
                .create(HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH);
        ProblemDetail withoutTracer = withoutTracer()
                .create(HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH);

        assertThat(withoutSpan.getProperties()).doesNotContainKey(ProblemFactory.TRACE_ID);
        assertThat(withoutTracer.getProperties()).doesNotContainKey(ProblemFactory.TRACE_ID);
    }

    private static ProblemFactory withoutTracer() {
        return new ProblemFactory(CATALOG, new DefaultListableBeanFactory().getBeanProvider(Tracer.class));
    }

    private static ObjectProvider<Tracer> provider(Tracer tracer) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("tracer", tracer);
        return beans.getBeanProvider(Tracer.class);
    }
}
