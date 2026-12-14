package com.ticketing.platform.security;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Her servisin güvenlik zinciri (ADR-0013). Servis bu kütüphaneyi classpath'e aldığında kendiliğinden devreye girer; servis
 * kodunda güvenlik sınıfı yazılmaz.
 *
 * <ul>
 *   <li>Her istek {@code Authorization: Bearer <JWT>} ister. Token yoksa veya geçersizse 401 döner.
 *   <li>Token'ı Spring Boot'un {@code JwtDecoder}'ı doğrular: imza (Keycloak'ın JWKS anahtarları), {@code exp},
 *       {@code iss} ve {@code aud}. Ayarlar {@link SecurityDefaultsEnvironmentPostProcessor}'dan gelir.
 *   <li>Sağlık ve bilgi uç noktaları token istemez: Docker ve Kubernetes probe'ları token taşımaz.
 *   <li>Oturum yok (STATELESS): her istek kendi token'ıyla gelir, sunucu kimseyi hatırlamaz.
 *   <li>CSRF kapalı: CSRF, tarayıcının otomatik gönderdiği cookie'leri kötüye kullanır. Bearer token'ı tarayıcı otomatik
 *       göndermez, bu yüzden bu API'de CSRF saldırı yüzeyi yoktur.
 * </ul>
 *
 * <p>Spring Boot'un kendi varsayılan zinciri ({@code anyRequest().authenticated()}), bizim {@link SecurityFilterChain}
 * bean'imiz olduğu için devre dışı kalır ({@code @ConditionalOnDefaultServletWebSecurity}). {@code before}, bizim bean'imizin
 * önce tanımlanmasını garanti eder.
 *
 * <p>Bu sınıf {@code @WebMvcTest} slice'ına da eklenir (META-INF/spring/...WebMvcTest.imports): slice testleri de
 * aynı kurallarla çalışır, test ile üretim arasında fark kalmaz.
 */
@AutoConfiguration(
        before = {ServletWebSecurityAutoConfiguration.class, OAuth2ResourceServerWebSecurityAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class TicketingSecurityAutoConfiguration {

    /** Token istemeyen yollar. Yalnızca altyapı içindir; iş uç noktası bu listeye girmez. */
    static final String[] PUBLIC_PATHS = {"/actuator/health", "/actuator/health/**", "/actuator/info"};

    @Bean
    SecurityFilterChain ticketingSecurityFilterChain(HttpSecurity http) {
        return http.authorizeHttpRequests(requests -> requests.requestMatchers(PUBLIC_PATHS)
                        .permitAll()
                        // Hata sayfasına iç yönlendirme (ERROR dispatch) yeniden kimlik istemez. Yoksa izinli bir yolda
                        // oluşan
                        // 404 veya 500, token'sız istekte 401'e dönüşür ve gerçek hata gizlenir.
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
