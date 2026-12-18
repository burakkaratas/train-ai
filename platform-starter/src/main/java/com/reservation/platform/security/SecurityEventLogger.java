package com.reservation.platform.security;

import jakarta.servlet.http.HttpServletRequest;
import org.aopalliance.intercept.MethodInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * <p>Satır ECS alanlarıyla (ADR-0018): {@code event.action} ({@value #DENIED} ya da {@value #FAILED}),
 * {@code event.outcome}, HTTP'deyse {@code url.path}, method security'deyse çağrılan metot. Kullanıcı ({@code user.id})
 * token doğrulandıysa zaten satırda (UserLogContextFilter). Yanıtın kendisi (401, 403, ProblemDetail) değişmez.
 */
final class SecurityEventLogger {

    static final String DENIED = "authorization-denied";
    static final String FAILED = "authentication-failed";

    private static final Logger LOG = LoggerFactory.getLogger(SecurityEventLogger.class);

    @EventListener
    void onDenied(AuthorizationDeniedEvent<?> event) {
        Authentication authentication = event.getAuthentication().get();
        var line = LOG.atWarn().addKeyValue("event.action", DENIED).addKeyValue("event.outcome", "failure");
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
        LOG.atWarn()
                .addKeyValue("event.action", FAILED)
                .addKeyValue("event.outcome", "failure")
                .log(
                        "Authentication failed ({}): {}",
                        event.getException().getClass().getSimpleName(),
                        event.getException().getMessage());
    }
}
