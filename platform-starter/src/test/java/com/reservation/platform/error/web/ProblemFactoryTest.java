package com.reservation.platform.error.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Scope;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * Hata yanıtının gövdesi (ADR-0016): başlık katalogdan, yoksa HTTP'nin ifadesinden; traceId yalnızca bir iz varsa.
 * Uygulama içinde traceId'nin loglarla aynı olduğunu {@code ProblemDetailIT} denetler.
 */
class ProblemFactoryTest {

    private static final ClasspathErrorCatalog CATALOG = new ClasspathErrorCatalog(Locale.forLanguageTag("tr"));
    private static final ProblemFactory FACTORY = new ProblemFactory(CATALOG);
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    @Test
    void theTitleIsTranslatedWhenTheCatalogHasIt() {
        ProblemDetail problem = FACTORY.create(HttpStatus.CONFLICT, "PLT-BUS-0003", List.of(), Locale.ENGLISH);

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
        return FACTORY.create(status, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH)
                .getTitle();
    }

    /** İz OpenTelemetry bağlamından okunur: o anki span'in traceId'si (ADR-0061). */
    @Test
    void theTraceIdComesFromTheCurrentSpan() {
        SpanContext context = SpanContext.create(TRACE_ID, SPAN_ID, TraceFlags.getSampled(), TraceState.getDefault());
        ProblemDetail problem;
        try (Scope _ = Span.wrap(context).makeCurrent()) {
            problem = FACTORY.create(
                    HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH);
        }

        assertThat(problem.getProperties()).containsEntry(ProblemFactory.TRACE_ID, TRACE_ID);
    }

    /** Örneklenmeyen span de bir izdir: traceId yine yazılır, loglar ve hata yanıtı onu taşır. */
    @Test
    void anUnsampledSpanStillHasATraceId() {
        SpanContext context = SpanContext.create(TRACE_ID, SPAN_ID, TraceFlags.getDefault(), TraceState.getDefault());
        ProblemDetail problem;
        try (Scope _ = Span.wrap(context).makeCurrent()) {
            problem = FACTORY.create(
                    HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH);
        }

        assertThat(problem.getProperties()).containsEntry(ProblemFactory.TRACE_ID, TRACE_ID);
    }

    /** İz yoksa (izleme kapalı ya da istek dışında) alan hiç yazılmaz, boş değerle değil. */
    @Test
    void withoutASpanThereIsNoTraceId() {
        ProblemDetail problem = FACTORY.create(
                HttpStatus.INTERNAL_SERVER_ERROR, PlatformErrorCodes.UNEXPECTED, List.of(), Locale.ENGLISH);

        assertThat(problem.getProperties()).doesNotContainKey(ProblemFactory.TRACE_ID);
    }
}
