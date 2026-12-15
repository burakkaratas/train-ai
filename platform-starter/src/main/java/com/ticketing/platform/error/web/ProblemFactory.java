package com.ticketing.platform.error.web;

import com.ticketing.platform.error.catalog.ErrorCatalog;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * Bütün hata yanıtlarının tek kaynağı. MVC'nin exception handler'ı da güvenlik zincirinin 401/403 yanıtları da
 * ProblemDetail'i burada üretir; biçim tek yerde tanımlıdır.
 *
 * <ul>
 *   <li>{@code type} yazılmaz ({@code about:blank}): sorunun türü HTTP durumundan fazlasını anlatmaz.
 *   <li>{@code title}: durumun Türkçe ifadesi ({@code problem.title.409} → "Çakışma"). RFC 9457'ye göre aynı sorunda
 *       değişmez.
 *   <li>{@code detail}: koddan, katalogdaki mesaj. İstemcinin sorunu düzeltmesine yardım eder; iç ayrıntı içermez.
 *   <li>{@code errorCode}: makinenin okuyacağı alan. İstemci {@code detail} metnini değil bunu karşılaştırır.
 *   <li>{@code traceId}: isteğin izi. Destek ekibi bununla logdaki kaydı bulur.
 * </ul>
 *
 * <p>{@code instance} yazılmaz: Spring 7.1 onu artık istek yoluyla doldurmuyor, hatanın o anki örneğini zaten
 * {@code traceId} tanımlıyor.
 */
public final class ProblemFactory {

    public static final String ERROR_CODE = "errorCode";
    public static final String TRACE_ID = "traceId";
    public static final String ERRORS = "errors";

    private final ErrorCatalog catalog;
    private final ObjectProvider<Tracer> tracer;

    public ProblemFactory(ErrorCatalog catalog, ObjectProvider<Tracer> tracer) {
        this.catalog = catalog;
        this.tracer = tracer;
    }

    public ProblemDetail create(HttpStatusCode status, String code, List<@Nullable Object> args) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setTitle(title(status));
        problem.setDetail(catalog.message(code, args));
        problem.setProperty(ERROR_CODE, code);
        traceId().ifPresent(traceId -> problem.setProperty(TRACE_ID, traceId));
        return problem;
    }

    private String title(HttpStatusCode status) {
        return catalog.find("problem.title." + status.value(), List.of()).orElseGet(() -> {
            HttpStatus known = HttpStatus.resolve(status.value());
            return known == null ? String.valueOf(status.value()) : known.getReasonPhrase();
        });
    }

    private Optional<String> traceId() {
        Tracer current = tracer.getIfAvailable();
        Span span = current == null ? null : current.currentSpan();
        return span == null ? Optional.empty() : Optional.of(span.context().traceId());
    }
}
