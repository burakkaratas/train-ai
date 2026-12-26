package com.reservation.webbff.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * CSRF belirtecini her istekte yükler ki çerez yazılsın (Spring Security belgesindeki SPA deseni). Spring Security 6'dan
 * beri belirteç tembel yüklenir: kimse {@code getToken()} demezse {@code XSRF-TOKEN} çerezi yanıta girmez; tarayıcı
 * uygulaması ilk yazan isteğinde başlığa koyacak değeri bulamazdı.
 */
final class CsrfCookieFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token) {
            // Yan etki: deferred token çözülür ve CookieCsrfTokenRepository çerezi yanıta yazar.
            token.getToken();
        }
        chain.doFilter(request, response);
    }
}
