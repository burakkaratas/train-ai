package com.reservation.backoffice.adapter.in.ui;

import com.reservation.platform.security.ReservationLogin;
import com.reservation.platform.security.ReservationLoginSecurity;
import com.reservation.platform.security.Roles;
import com.vaadin.flow.spring.security.VaadinSecurityConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Backoffice'in güvenlik zinciri (ADR-0089): giriş, roller ve log platformdan ({@link ReservationLoginSecurity}),
 * Vaadin'in kendi istekleri ve CSRF'i Vaadin'den ({@link VaadinSecurityConfigurer}).
 *
 * <ul>
 *   <li>Girişsiz istek Keycloak'a yönlenir; kendi giriş sayfamız yok.
 *   <li><b>Yalnızca ADMIN:</b> platformun açık yolları (sağlık, hata) dışındaki her istek {@code ROLE_ADMIN} ister,
 *       Vaadin'in kendi istekleri ve dosyaları da; giriş yapmış ama yönetici olmayan kullanıcı 403 alır, arayüzün ilk
 *       sayfası bile açılmaz. Kural Vaadin'inkilerden önce yazılır: Vaadin erişilebilir gördüğü rotaya ve kendi
 *       isteklerine HTTP katmanında izin verir, denetimi gezinmeye bırakır; sayfa 200 döner, red sonra gelir.
 *       Görünümlerdeki {@code @RolesAllowed} ikinci kat: Vaadin'in gezinme denetimi de aynı rolü ister.
 *   <li>CSRF açık: kimlik oturum çerezinde, tarayıcı onu kendiliğinden gönderir (ADR-0013'teki API'nin tersi).
 *       Vaadin her isteğe kendi CSRF belirtecini koyar.
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class UiSecurityConfiguration {

    @Bean
    SecurityFilterChain backofficeSecurityFilterChain(HttpSecurity http, ReservationLoginSecurity login) {
        login.apply(http);
        http.authorizeHttpRequests(
                requests -> requests.requestMatchers(_ -> true).hasRole(Roles.ADMIN));
        http.with(
                VaadinSecurityConfigurer.vaadin(),
                vaadin -> vaadin.oauth2LoginPage(ReservationLogin.LOGIN_PAGE)
                        .logoutSuccessHandler(login.logoutSuccessHandler())
                        .anyRequest(any -> any.hasRole(Roles.ADMIN)));
        return http.build();
    }
}
