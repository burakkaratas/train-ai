package com.reservation.platform.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Kimliği doğrulanmış isteğin her log satırına kullanıcı kimliğini ekler (ADR-0018): ECS alanı {@value #USER_ID}.
 *
 * <p><b>Yalnızca token'ın {@code sub} değeri</b>: Keycloak'ın verdiği, takma ad niteliğinde bir UUID. Kullanıcı adı,
 * e-posta, isim loga girmez (KVKK/GDPR: veri en aza indirilir). Destek ekibi bir şikâyette kullanıcının UUID'siyle
 * onun isteklerini bulur; UUID'nin kime ait olduğunu yalnızca Keycloak'a erişimi olan biri çözebilir.
 *
 * <p>Güvenlik zincirine token doğrulamasından hemen sonra eklenir ({@code ReservationSecurityAutoConfiguration}). 403
 * yanıtı ve controller'ın logları bu filtrenin içinde oluşur, ikisi de {@code user.id} taşır. Değer istek bitince
 * silinir: thread (sanal ya da değil) başka bir isteğe geçtiğinde eski kullanıcı loga sızmaz.
 *
 * <p>Bean değildir: bean olsaydı Spring Boot onu servlet filtresi olarak bir kez daha kaydederdi.
 */
public final class UserLogContextFilter extends OncePerRequestFilter {

    /** ECS'deki kullanıcı alanı. */
    public static final String USER_ID = "user.id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)
                || jwt.getToken().getSubject() == null) {
            chain.doFilter(request, response);
            return;
        }
        String subject = jwt.getToken().getSubject();
        // Erişim satırı (AccessLogFilter) istek bitince, MDC temizlendikten sonra okur (ADR-0060).
        request.setAttribute(ReservationRequestAttributes.USER_ID, subject);
        try (MDC.MDCCloseable _ = MDC.putCloseable(USER_ID, subject)) {
            chain.doFilter(request, response);
        }
    }
}
