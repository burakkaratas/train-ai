package com.reservation.platform.security;

import com.reservation.platform.error.web.ProblemAccessDeniedHandler;
import com.reservation.platform.error.web.ProblemAuthenticationEntryPoint;
import com.reservation.platform.error.web.ReservationErrorAutoConfiguration;
import com.reservation.platform.logging.UserLogContextFilter;
import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authorization.AuthorizationEventPublisher;
import org.springframework.security.authorization.SpringAuthorizationEventPublisher;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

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
 *   <li>Roller {@code realm_access.roles} claim'inden okunur ({@link KeycloakRealmRoleConverter}) ve
 *       {@code ADMIN > PROVIDER > CUSTOMER} hiyerarşisiyle {@code @PreAuthorize} ifadelerinde kullanılır (ADR-0014).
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
        after = ReservationErrorAutoConfiguration.class,
        before = {ServletWebSecurityAutoConfiguration.class, OAuth2ResourceServerWebSecurityAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
// Method security (ADR-0014): @PreAuthorize("hasRole('PROVIDER')") her serviste çalışır.
@EnableMethodSecurity
public final class ReservationSecurityAutoConfiguration {

    /** Token istemeyen yollar. Yalnızca altyapı içindir; iş uç noktası bu listeye girmez. */
    static final String[] PUBLIC_PATHS = {"/actuator/health", "/actuator/health/**", "/actuator/info"};

    /**
     * Ana zincir: her istek Bearer token ister (resource server).
     *
     * <p>CSRF kapalı (Sonar {@code java:S4502}): kimlik yalnızca {@code Authorization} başlığındaki token, oturum ve
     * çerez yok ({@code STATELESS}). CSRF saldırısı tarayıcının kendiliğinden gönderdiği bir kimliğe (çerez) dayanır;
     * başlığı tarayıcı kendiliğinden eklemez.
     */
    @Bean
    @SuppressWarnings("java:S4502")
    // ADR-0089: tarayıcı girişli uygulamada (reservation.security.mode=login) zinciri uygulama kurar.
    @ConditionalOnProperty(
            name = ReservationLogin.MODE_PROPERTY,
            havingValue = "resource-server",
            matchIfMissing = true)
    SecurityFilterChain reservationSecurityFilterChain(
            HttpSecurity http,
            ProblemAuthenticationEntryPoint authenticationEntryPoint,
            ProblemAccessDeniedHandler accessDeniedHandler) {
        var jwtConverter = new JwtAuthenticationConverter();
        jwtConverter.setJwtGrantedAuthoritiesConverter(new KeycloakRealmRoleConverter());
        return http.authorizeHttpRequests(requests -> requests.requestMatchers(PUBLIC_PATHS)
                        .permitAll()
                        // Hata sayfasına iç yönlendirme (ERROR dispatch) yeniden kimlik istemez. Yoksa izinli bir
                        // yolda oluşan 404 veya 500, token'sız istekte 401'e dönüşür ve gerçek hata gizlenir.
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                // ADR-0016: 401 ve 403 de ProblemDetail gövdesi taşır. İki yerde: resource server, token'ı olan
                // isteklerin retlerini; exceptionHandling, token'sız isteği ve @PreAuthorize reddini işler.
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                // ADR-0018: token doğrulandıktan sonraki her log satırı user.id (token'ın sub'ı) taşır.
                .addFilterAfter(new UserLogContextFilter(), BearerTokenAuthenticationFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    /**
     * {@code ADMIN > PROVIDER > CUSTOMER}. Method security bu bean'i kendiliğinden kullanır
     * ({@code RoleAuthorizationIT}: ada, PROVIDER isteyen uç noktaya girer). {@code static}: Spring Security
     * belgelerindeki örnek de böyledir; altyapı bean'i, yapılandırma sınıfı oluşturulmadan önce hazır olur.
     */
    @Bean
    static RoleHierarchy reservationRoleHierarchy() {
        return RoleHierarchyImpl.withDefaultRolePrefix()
                .role(Roles.ADMIN)
                .implies(Roles.PROVIDER)
                .role(Roles.PROVIDER)
                .implies(Roles.CUSTOMER)
                .build();
    }

    /**
     * Yetki reddi bir uygulama olayı olarak yayınlanır (ADR-0043). Filtre zinciri yayıncısız da yayınlar; method
     * security ({@code @PreAuthorize}) yalnızca bu bean varsa yayınlar. Spring'in yayıncısı yalnızca retleri yayınlar,
     * izinler her istekte olurdu.
     */
    @Bean
    AuthorizationEventPublisher reservationAuthorizationEventPublisher(ApplicationEventPublisher publisher) {
        return new SpringAuthorizationEventPublisher(publisher);
    }

    /** Reddedilen istekleri loglar (ADR-0043). */
    @Bean
    SecurityEventLogger reservationSecurityEventLogger() {
        return new SecurityEventLogger();
    }

    /** Controller metotlarına {@link AuthenticatedUser} parametresi. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(WebMvcConfigurer.class)
    static class AuthenticatedUserWebConfiguration implements WebMvcConfigurer {

        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
            resolvers.add(new AuthenticatedUserArgumentResolver());
        }
    }
}
