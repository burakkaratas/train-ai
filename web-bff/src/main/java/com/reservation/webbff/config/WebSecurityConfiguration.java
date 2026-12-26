package com.reservation.webbff.config;

import com.reservation.platform.error.web.ProblemAuthenticationEntryPoint;
import com.reservation.platform.security.ReservationLogin;
import com.reservation.platform.security.ReservationLoginSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;

/**
 * web-bff'in güvenlik zinciri (ADR-0095, ADR-0096): giriş, roller, çıkış ve log platformdan
 * ({@link ReservationLoginSecurity}); burada tarayıcı uygulamasına özgü kurallar.
 *
 * <ul>
 *   <li><b>Her istek giriş ister</b> (platformun açık yolları dışında): sayfa kabuğu ({@code /}, {@code /provider/**}) ve
 *       statik dosyalar da. Rol denetimi burada yok: sağlayıcı paneli kabuğu herkese açılır ve 403 ekranını kendi
 *       dilinde gösterir; gerçek koruma API'de (servisler, ADR-0014).
 *   <li><b>XHR'ye yönlendirme yok:</b> {@code /api/**} kimliksizse 401 ve ProblemDetail (platformun giriş noktası); sayfa
 *       yolları Keycloak'a yönlendirilir. Uygulama 401'de sayfayı yeniden yükler, giriş sonrası kaldığı yola döner: saved
 *       request yalnızca sayfa istekleri için tutulur, bir {@code /api} isteği giriş sonrası hedef olmaz.
 *   <li><b>CSRF</b> Spring Security'nin SPA deseni: belirteç okunabilir {@code XSRF-TOKEN} çerezinde
 *       ({@code HttpOnly} değil), yazan istek onu {@code X-XSRF-TOKEN} başlığında ya da {@code _csrf} alanında (çıkış
 *       formu) getirir. Çerez her yanıtta tazelenir ({@link CsrfCookieFilter}). Kimlik {@code HttpOnly} oturum çerezinde;
 *       tarayıcı onu kendiliğinden gönderir, bu yüzden belirteç gerekir (ADR-0013'teki bearer API'nin tersi).
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class WebSecurityConfiguration {

    static final String API = "/api/**";

    // CSRF çerezi tasarım gereği HttpOnly değil (ADR-0095): tarayıcı uygulaması değeri okuyup X-XSRF-TOKEN başlığına
    // koyar;
    // kimlik ayrı, HttpOnly SESSION çerezinde. Sonar S3330 bunu "HttpOnly olmayan çerez" diye işaretler.
    @SuppressWarnings("java:S3330")
    @Bean
    SecurityFilterChain webBffSecurityFilterChain(
            HttpSecurity http, ReservationLoginSecurity login, ProblemAuthenticationEntryPoint apiEntryPoint) {
        login.apply(http);
        var requestCache = new HttpSessionRequestCache();
        requestCache.setRequestMatcher(new NegatedRequestMatcher(
                PathPatternRequestMatcher.withDefaults().matcher(API)));
        var csrfTokenHandler = new CsrfTokenRequestAttributeHandler();
        return http.authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint(apiEntryPoint)))
                .requestCache(cache -> cache.requestCache(requestCache))
                .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(csrfTokenHandler))
                .addFilterAfter(new CsrfCookieFilter(), LogoutFilter.class)
                .build();
    }

    /**
     * Kimlik yoksa: {@code /api} sorun gövdesi (401), kalan her yol Keycloak'a yönlendirme. Açıkça verilir: eşlemelerle
     * ({@code defaultAuthenticationEntryPointFor}) oauth2Login kendi yönlendirmesini de ekler ve sıra ona kalabilir.
     */
    private static AuthenticationEntryPoint entryPoint(AuthenticationEntryPoint apiEntryPoint) {
        return DelegatingAuthenticationEntryPoint.builder()
                .addEntryPointFor(
                        apiEntryPoint, PathPatternRequestMatcher.withDefaults().matcher(API))
                .defaultEntryPoint(new LoginUrlAuthenticationEntryPoint(ReservationLogin.LOGIN_PAGE))
                .build();
    }
}
