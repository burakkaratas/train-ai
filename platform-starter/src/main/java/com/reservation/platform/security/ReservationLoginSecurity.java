package com.reservation.platform.security;

import com.reservation.platform.logging.UserLogContextFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;

/**
 * Tarayıcı girişli uygulamanın güvenlik zincirine platformun parçaları (ADR-0089). Zinciri uygulama kurar, çünkü arayüz
 * çerçevesinin de kuralları var (Vaadin'in iç istekleri, CSRF); platform girişin kendisini, rolleri ve logu verir:
 *
 * <pre>{@code
 * @Bean
 * SecurityFilterChain security(HttpSecurity http, ReservationLoginSecurity login) {
 *     login.apply(http);
 *     http.with(VaadinSecurityConfigurer.vaadin(), vaadin -> vaadin.oauth2LoginPage(ReservationLogin.LOGIN_PAGE)
 *             .logoutSuccessHandler(login.logoutSuccessHandler()));
 *     return http.build();
 * }
 * }</pre>
 *
 * <ul>
 *   <li>Sağlık uçları ve hata sayfasına iç yönlendirme kimliksiz, resource server zincirindeki gibi.
 *   <li>Giriş Keycloak'la (Authorization Code); roller access token'dan ({@link KeycloakOidcUserService}).
 *   <li>Çıkış Keycloak'ta da ({@link KeycloakLogoutSuccessHandler}).
 *   <li>Her log satırı {@code user.id} taşır ({@link UserLogContextFilter}, ADR-0018); 403'ün satırı da.
 * </ul>
 */
public final class ReservationLoginSecurity {

    private final KeycloakOidcUserService users;
    private final LogoutSuccessHandler logout;

    ReservationLoginSecurity(KeycloakOidcUserService users, LogoutSuccessHandler logout) {
        this.users = users;
        this.logout = logout;
    }

    /** Platformun parçalarını zincire ekler; zincirin geri kalanı (yetki kuralları, CSRF) uygulamanın. */
    public HttpSecurity apply(HttpSecurity http) {
        return http.authorizeHttpRequests(
                        requests -> requests.requestMatchers(ReservationSecurityAutoConfiguration.PUBLIC_PATHS)
                                .permitAll()
                                .dispatcherTypeMatchers(DispatcherType.ERROR)
                                .permitAll())
                .oauth2Login(login -> login.userInfoEndpoint(userInfo -> userInfo.oidcUserService(users)))
                .logout(logoutConfig -> logoutConfig.logoutSuccessHandler(logout))
                .addFilterAfter(new UserLogContextFilter(), AnonymousAuthenticationFilter.class);
    }

    /** Keycloak'ta da çıkış; arayüz çerçevesi çıkışı kendisi kuruyorsa ona verilir. */
    public LogoutSuccessHandler logoutSuccessHandler() {
        return logout;
    }
}
