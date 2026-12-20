package com.reservation.platform.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Erişim logu (ADR-0060): istek başına <b>tek</b> satır, istek bitince, bilgi yoğun ("canonical log line"). Gateway'de
 * açıktır ({@code reservation.logging.access-log=true}); servislerde kapalı, aynı istek iki kez yazılmaz.
 *
 * <p>Alanlar ECS adlarıyla: yöntem, durum kodu, yol (sorgu dizgesi yok: sır taşıyabilir), eşleşen rota, süre
 * (nanosaniye), hata yanıtı varsa {@code errorCode}, token doğrulandıysa {@code user.id}; iz kimliği MDC'den gelir.
 * Satır {@link LogTypes#ACCESS} işaretiyle Loki'de {@code log_type="access"} akışına düşer. Mesaj sabittir; sorgu
 * alanlar üzerinden: {@code {log_type="access"} | http_response_status_code >= 500}.
 *
 * <p>Sağlık yoklamaları ({@code /actuator/**}) yazılmaz: compose ve Kubernetes birkaç saniyede bir sorar. Zincirden
 * exception çıkarsa satır yine yazılır (durum 500) ve exception sürer; loglama hatası isteği düşürmez.
 */
public final class AccessLogFilter extends OncePerRequestFilter {

    static final String ACTION = "http.request";
    static final String MESSAGE = "HTTP request completed";

    private static final Logger LOG = LoggerFactory.getLogger(AccessLogFilter.class);

    private final String managementBasePath;

    public AccessLogFilter(String managementBasePath) {
        this.managementBasePath = managementBasePath;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith(managementBasePath);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        boolean failed = false;
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException failure) {
            failed = true;
            throw failure;
        } finally {
            log(
                    request,
                    failed ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : response.getStatus(),
                    System.nanoTime() - start);
        }
    }

    private static void log(HttpServletRequest request, int status, long nanos) {
        EventOutcome outcome = status >= 500 ? EventOutcome.FAILURE : EventOutcome.SUCCESS;
        LoggingEventBuilder line = LogEvents.event(LOG.atInfo().addMarker(LogTypes.ACCESS), ACTION, outcome)
                .addKeyValue(LogFields.HTTP_REQUEST_METHOD, request.getMethod())
                .addKeyValue(LogFields.HTTP_RESPONSE_STATUS_CODE, status)
                .addKeyValue(LogFields.URL_PATH, request.getRequestURI())
                .addKeyValue(LogFields.EVENT_DURATION, nanos);
        String route = route(request);
        if (route != null) {
            line = line.addKeyValue(LogFields.HTTP_ROUTE, route);
        }
        Object errorCode = request.getAttribute(ReservationRequestAttributes.ERROR_CODE);
        if (errorCode != null) {
            line = line.addKeyValue(LogFields.ERROR_CODE, errorCode);
        }
        Object userId = request.getAttribute(ReservationRequestAttributes.USER_ID);
        if (userId != null) {
            line = line.addKeyValue(LogFields.USER_ID, userId);
        }
        line.log(MESSAGE);
    }

    /** Eşleşen şablon: controller'da MVC'nin ({@code /api/v1/bookings/{id}}), gateway'de rotanın yol deseni. */
    private static @Nullable String route(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern == null) {
            pattern = request.getAttribute(RouterFunctions.MATCHING_PATTERN_ATTRIBUTE);
        }
        return switch (pattern) {
            case null -> null;
            case PathPattern path -> path.getPatternString();
            default -> pattern.toString();
        };
    }
}
