package com.reservation.platform.error.web;

import com.reservation.platform.logging.ReservationRequestAttributes;
import com.reservation.platform.error.PlatformErrorCodes;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.servlet.LocaleResolver;

/**
 * 403: token geçerli ama rol yetmiyor ({@code @PreAuthorize}).
 *
 * <p>Sahiplik reddi buraya gelmez: o bir iş kuralıdır, domain {@code BusinessException(ACCESS_DENIED, ...)} atar ve
 * servisin kendi kodunu taşır (ör. {@code INV-BUS-0004}). İki 403'ü {@code errorCode} ayırır.
 *
 * <p>Başlığı ({@code WWW-Authenticate: Bearer error="insufficient_scope"}) Spring Security'nin
 * {@link BearerTokenAccessDeniedHandler}'ı yazar; biz gövdeyi ekleriz.
 */
public final class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    private final AccessDeniedHandler bearer = new BearerTokenAccessDeniedHandler();
    private final ProblemFactory problems;
    private final ProblemResponseWriter writer;
    private final LocaleResolver locales;

    ProblemAccessDeniedHandler(ProblemFactory problems, ProblemResponseWriter writer, LocaleResolver locales) {
        this.problems = problems;
        this.writer = writer;
        this.locales = locales;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException, ServletException {
        bearer.handle(request, response, ex);
        request.setAttribute(ReservationRequestAttributes.ERROR_CODE, PlatformErrorCodes.ACCESS_DENIED);
        // MVC'den önce çalışır: dil çözücüsü doğrudan çağrılır (LocaleContextHolder burada henüz bizim değil).
        Locale locale = locales.resolveLocale(request);
        writer.write(
                response,
                problems.create(HttpStatus.FORBIDDEN, PlatformErrorCodes.ACCESS_DENIED, List.of(), locale),
                locale);
    }
}
