package com.reservation.platform.security;

import com.reservation.platform.logging.SecurityEvent;
import jakarta.servlet.http.HttpServletRequest;
import org.aopalliance.intercept.MethodInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.security.core.Authentication;

/**
 * Reddedilen istekler her serviste aynı satırla loglanır (ADR-0043). Spring Security reddi bir uygulama olayı olarak
 * yayınlar; platform onu dinler, servis bir şey yazmaz.
 *
 * <ul>
 *   <li><b>{@link AuthorizationDeniedEvent}:</b> token'sız istek (filtre zinciri, {@code authenticated()}) ve
 *       yetmeyen rol ({@code @PreAuthorize}). İkincisinin yayıncısını platform tanımlar
 *       ({@code SpringAuthorizationEventPublisher}); Spring Security'de method security için varsayılan yayıncı yok.
 *   <li><b>{@link AbstractAuthenticationFailureEvent}:</b> geçersiz token (imza, süre, {@code iss}, {@code aud}).
 * </ul>
 *
 * <p>Satır güvenlik olayıdır (ADR-0060, {@link SecurityEvent}): OWASP adı {@code event.action}'da
 * ({@code authz_fail}, {@code authn_login_fail}), {@code tags: ["security"]}, HTTP'deyse {@code url.path}, method
 * security'deyse çağrılan metot. Kullanıcı ({@code user.id}) token doğrulandıysa zaten satırda
 * (UserLogContextFilter). Yanıtın kendisi (401, 403, ProblemDetail) değişmez.
 */
final class SecurityEventLogger {

    private static final Logger LOG = LoggerFactory.getLogger(SecurityEventLogger.class);

    @EventListener
    void onDenied(AuthorizationDeniedEvent<?> event) {
        Authentication authentication = event.getAuthentication().get();
        LoggingEventBuilder line = SecurityEvent.AUTHZ_FAIL.warn(LOG);
        Object source = event.getSource();
        if (source instanceof HttpServletRequest request) {
            line = line.addKeyValue("url.path", request.getRequestURI());
        } else if (source instanceof MethodInvocation invocation) {
            line = line.addKeyValue(
                    "code.function",
                    invocation.getMethod().getDeclaringClass().getSimpleName() + "."
                            + invocation.getMethod().getName());
        }
        line.log(
                "Authorization denied for {}: {}",
                authentication == null ? "anonymous" : authentication.getName(),
                event.getAuthorizationResult());
    }

    @EventListener
    void onFailure(AbstractAuthenticationFailureEvent event) {
        // Exception setCause ile: türü ve mesajı error.* alanlarına girer; token'ın kendisi hiçbir yerde yok.
        SecurityEvent.AUTHN_LOGIN_FAIL.warn(LOG).setCause(event.getException()).log("Authentication failed");
    }
}
