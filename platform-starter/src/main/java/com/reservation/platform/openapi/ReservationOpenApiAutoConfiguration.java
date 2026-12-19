package com.reservation.platform.openapi;

import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.security.AuthenticatedService;
import com.reservation.platform.security.AuthenticatedUser;
import com.reservation.platform.security.ReservationSecurityAutoConfiguration;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Her servisin API belgesi (ADR-0015). Belge koddan üretilir (springdoc): controller'lar, DTO'lar ve Bean Validation
 * kısıtları ({@code @NotBlank}, {@code @Max(100)}) belgeye kendiliğinden girer; ayrıca bir YAML dosyası yazılmaz.
 *
 * <ul>
 *   <li>{@code /v3/api-docs}: OpenAPI 3.1 belgesi (JSON; {@code /v3/api-docs.yaml} YAML).
 *   <li>{@code /swagger-ui.html}: belgeyi okuyan ve isteği deneyen arayüz. "Authorize" düğmesi Keycloak'ın giriş
 *       sayfasına gider (Authorization Code + PKCE, {@code reservation-web} istemcisi); dönen token sonraki isteklere
 *       {@code Authorization: Bearer} olarak eklenir.
 *   <li>İki güvenlik şeması vardır, biri yeter: {@code keycloak} (tarayıcıyla giriş) ve {@code bearer} (komut satırında
 *       alınmış token'ı yapıştırmak için).
 *   <li>Her işlemin istediği roller {@code @PreAuthorize}'dan okunur ({@link AuthorizationOperationCustomizer}).
 *   <li>Record'larda zorunlu alanlar ve {@code @NotBlank} ({@link RecordContractModelConverter}); hata yanıtlarının
 *       gövdesi RFC 9457 ProblemDetail ({@link ProblemResponseCustomizer}, {@link ProblemSchema}, ADR-0016).
 *   <li>Koşullu istek alan işlemlerde {@code If-Match} ve 412 ({@link ConditionalRequestOperationCustomizer}, ADR-0028).
 *   <li>Tekrarlanabilir işlemlerde zorunlu {@code Idempotency-Key}, 409 ve 422 ({@link IdempotentRequestOperationCustomizer}, ADR-0047).
 * </ul>
 *
 * <p>Belge ve arayüz token istemez: Swagger UI giriş yapılmadan önce belgeyi okuyabilmeli. İş uç noktaları yine token
 * ister; belge yalnızca neyin var olduğunu söyler, erişim vermez. Kapatmak için:
 * {@code springdoc.api-docs.enabled=false}. O zaman bu sınıf hiç devreye girmez ve belge yolları da token ister.
 */
@AutoConfiguration(after = ReservationSecurityAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(OpenAPI.class)
@ConditionalOnBooleanProperty(name = "springdoc.api-docs.enabled", matchIfMissing = true)
public final class ReservationOpenApiAutoConfiguration {

    static final String KEYCLOAK_SCHEME = "keycloak";
    static final String BEARER_SCHEME = "bearer";
    static final String OPENID_SCOPE = "openid";

    static {
        // Controller parametresi ama istemcinin göndereceği bir şey değil: token'dan doldurulur (ADR-0014).
        // springdoc @AuthenticationPrincipal'ı kendisi gizler; bizim tipimizi bilmez.
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(AuthenticatedUser.class);
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(AuthenticatedService.class);
        // Aynı nedenle: If-Match başlığından doldurulur (ADR-0028); başlığı ConditionalRequestOperationCustomizer
        // yazar.
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(ExpectedVersion.class);
        // Idempotency-Key başlığından doldurulur (ADR-0047); başlığı IdempotentRequestOperationCustomizer yazar.
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(IdempotencyKey.class);
    }

    @Bean
    @ConditionalOnMissingBean
    OpenAPI reservationOpenApi(Environment environment) {
        String application = environment.getProperty("spring.application.name", "reservation");
        String issuer = environment.getRequiredProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri");
        return new OpenAPI()
                .info(new Info()
                        .title(application)
                        .version(environment.getProperty("spring.application.version", "dev"))
                        .description("Reservation platformu, " + application + " API'si. Deneme için \"Authorize\" ile"
                                + " Keycloak'a giriş yapın (kullanıcılar: README)."))
                // Göreli adres: istekler belgenin okunduğu sunucuya gider. Belge servisten okunursa servise, gateway
                // üzerinden okunursa gateway'e. Sunucu adresi belgeye gömülmez.
                .servers(List.of(new Server().url("/")))
                .components(new Components()
                        .addSecuritySchemes(
                                KEYCLOAK_SCHEME,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.OAUTH2)
                                        .description("Keycloak ile giriş: Authorization Code + PKCE")
                                        .flows(new OAuthFlows().authorizationCode(keycloakFlow(issuer))))
                        .addSecuritySchemes(
                                BEARER_SCHEME,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description("Başka yoldan alınmış access token (ör. step-01.13'teki"
                                                + " Get-Token)")))
                // İki ayrı gereksinim = "biri yeter" (OpenAPI'de liste elemanları VEYA ile bağlanır).
                .addSecurityItem(new SecurityRequirement().addList(KEYCLOAK_SCHEME, OPENID_SCOPE))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }

    /**
     * Giriş ve token adresleri açıkça yazılır; {@code openIdConnect} şeması ({@code openIdConnectUrl} ile discovery)
     * kullanılmaz. Swagger UI 5.36'da denendi: discovery belgesi "Authorize" penceresi açıldıktan sonra yüklendiği için
     * Keycloak bölümü ilk açılışta görünmüyor, ancak pencere kapatılıp açılınca çıkıyordu. Ayrıca discovery
     * Keycloak'ın tüm kapsamlarını ({@code kc-admin-api}, {@code service_account}...) listeliyordu. Bedeli: adres
     * düzeni Keycloak'a özgüdür ({@code /protocol/openid-connect/...}); kimlik sağlayıcı değişirse yalnızca bu metot
     * değişir.
     */
    static OAuthFlow keycloakFlow(String issuer) {
        return new OAuthFlow()
                .authorizationUrl(issuer + "/protocol/openid-connect/auth")
                .tokenUrl(issuer + "/protocol/openid-connect/token")
                .refreshUrl(issuer + "/protocol/openid-connect/token")
                .scopes(new Scopes().addString(OPENID_SCOPE, "OpenID Connect girişi"));
    }

    @Bean
    RecordContractModelConverter reservationRecordContractModelConverter() {
        return new RecordContractModelConverter();
    }

    @Bean
    ProblemResponseCustomizer reservationProblemResponseCustomizer() {
        return new ProblemResponseCustomizer();
    }

    @Bean
    ProblemSchema reservationProblemSchema() {
        return new ProblemSchema();
    }

    @Bean
    ConditionalRequestOperationCustomizer reservationConditionalRequestOperationCustomizer() {
        return new ConditionalRequestOperationCustomizer();
    }

    @Bean
    IdempotentRequestOperationCustomizer reservationIdempotentRequestOperationCustomizer() {
        return new IdempotentRequestOperationCustomizer();
    }

    @Bean
    AuthorizationOperationCustomizer reservationAuthorizationOperationCustomizer(RoleHierarchy roleHierarchy) {
        return new AuthorizationOperationCustomizer(roleHierarchy);
    }

    /**
     * Belge yolları için ayrı ve önce çalışan bir zincir. Ana zincir ({@link ReservationSecurityAutoConfiguration})
     * değişmez: belge kapatılınca bu bean yok olur, yollar ana zincirdeki "her istek token ister" kuralına düşer.
     *
     * <p>CSRF kapalı (Sonar {@code java:S4502}): bu yollar yalnızca okunur ({@code GET}), oturum ve çerez yok
     * ({@code STATELESS}); CSRF korumasının koruyacağı, tarayıcının kendiliğinden gönderdiği bir kimlik bilgisi yok.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @SuppressWarnings("java:S4502")
    SecurityFilterChain reservationApiDocsSecurityFilterChain(HttpSecurity http, Environment environment) {
        String apiDocs = environment.getProperty("springdoc.api-docs.path", "/v3/api-docs");
        String swaggerUi = environment.getProperty("springdoc.swagger-ui.path", "/swagger-ui.html");
        // "/v3/api-docs.yaml", "/v3/api-docs/**" desenine girmez: uzantı yeni bir yol segmenti değildir, ayrıca
        // yazılır (ilk denemede YAML belgesi 401 döndü).
        return http.securityMatcher(apiDocs, apiDocs + ".yaml", apiDocs + "/**", swaggerUi, "/swagger-ui/**")
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
