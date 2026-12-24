package com.reservation.platform.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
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
        String subject = subject(SecurityContextHolder.getContext().getAuthentication());
        if (subject == null) {
            chain.doFilter(request, response);
            return;
        }
        // Erişim satırı (AccessLogFilter) istek bitince, MDC temizlendikten sonra okur (ADR-0060).
        request.setAttribute(ReservationRequestAttributes.USER_ID, subject);
        // MDC log satırı için (ThreadLocal, Logback okur); Scoped Value (JEP 506) isteğin alt görevleri için
        // (RequestScope, ADR-0065). İkisi de zincirin dönüşünde kalkar.
        try (MDC.MDCCloseable _ = MDC.putCloseable(USER_ID, subject)) {
            runAs(subject, request, response, chain);
        }
    }

    /**
     * Token'ın {@code sub}'ı: API'de Bearer token'dan, tarayıcı girişinde (ADR-0089) oturumdaki kullanıcıdan (adı
     * {@code sub}, {@code LoginDefaultsEnvironmentPostProcessor}). Kimlik yoksa ya da anonimse yok.
     */
    private static @Nullable String subject(@Nullable Authentication authentication) {
        return switch (authentication) {
            case JwtAuthenticationToken jwt -> jwt.getToken().getSubject();
            case OAuth2AuthenticationToken login -> login.getName();
            case null, default -> null;
        };
    }

    /**
     * Zinciri kullanıcı bağlıyken çalıştırır. {@code ScopedValue.where(...).call(op)} tek bir checked exception tipi
     * taşır; {@code doFilter} iki tane atar ({@code ServletException}, {@code IOException}) ve ortak üst tipleri
     * {@code Exception} filtrenin imzasına sığmaz. Bu yüzden {@code run} ve zincirin hatası tipi korunarak dışarı
     * taşınır; yeni bir exception yaratılmaz (ADR-0016). {@code RuntimeException} zaten olduğu gibi geçer.
     */
    private static void runAs(
            String subject, HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var servletFailure = new AtomicReference<@Nullable ServletException>();
        var ioFailure = new AtomicReference<@Nullable IOException>();
        ScopedValue.where(RequestScope.USER_ID, subject).run(() -> {
            try {
                chain.doFilter(request, response);
            } catch (ServletException e) {
                servletFailure.set(e);
            } catch (IOException e) {
                ioFailure.set(e);
            }
        });
        ServletException servlet = servletFailure.get();
        if (servlet != null) {
            throw servlet;
        }
        IOException io = ioFailure.get();
        if (io != null) {
            throw io;
        }
    }
}
