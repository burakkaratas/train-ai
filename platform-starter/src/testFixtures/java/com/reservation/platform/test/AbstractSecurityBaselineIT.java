package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.management.ReadinessWarmup;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.authorization.method.AuthorizationAdvisor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Her servisin geçmesi gereken güvenlik tabanı (ADR-0013). Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class SecurityBaselineIT extends AbstractSecurityBaselineIT {}
 * }</pre>
 *
 * <p>ArchitectureTest gibi: kural bir kez yazılır, beş servis aynı kuralı çalıştırır. Bir servis güvenlik zincirini
 * kaybederse (ör. platform-starter bağımlılığı silinirse) o servisin build'i kırılır.
 *
 * <p>Keycloak gerekmez: token'sız istek doğrulayıcıya hiç ulaşmadan reddedilir. Gerçek token ile doğrulama
 * platform-starter'ın kendi testlerinde ve inventory-service ile api-gateway'in API testlerinde yapılır.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
public abstract class AbstractSecurityBaselineIT {

    @Autowired
    protected RestTestClient client;

    @Autowired
    protected Environment environment;

    @Autowired
    protected ApplicationContext context;

    @Test
    void healthNeedsNoToken() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
    }

    /** Kubernetes'in probe'ları (ADR-0050) token istemez ve her ortamda açık; gateway veritabanısız hazır olur. */
    @Test
    void probesNeedNoToken() {
        client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }

    /** Isınma (ADR-0051) bu serviste var ve readiness'tan önce çalıştı: ilk isteği 503 (henüz hazır değil) aldı. */
    @Test
    void warmupRunsBeforeReadiness() {
        ReadinessWarmup.Result result = context.getBean(ReadinessWarmup.class).result();
        assertThat(result.requests()).isPositive();
        assertThat(result.firstStatus()).isEqualTo(503);
    }

    @Test
    void apiRejectsRequestWithoutToken() {
        client.get()
                .uri("/api/v1/security-baseline")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                // RFC 6750 §3: 401 yanıtı, istemciye hangi kimlik doğrulama şemasını beklediğini söyler. Spring
                // Security 7
                // buna RFC 9728 resource_metadata adresini de ekler: Bearer
                // resource_metadata="http://.../.well-known/..."
                .expectHeader()
                .value(HttpHeaders.WWW_AUTHENTICATE, value -> assertThat(value).startsWith("Bearer"));
    }

    @Test
    void apiIgnoresNonBearerCredentials() {
        client.get()
                .uri("/api/v1/security-baseline")
                .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    /** {@code @PreAuthorize} ve rol hiyerarşisi bu serviste de etkin (ADR-0014). */
    @Test
    void methodSecurityAndRoleHierarchyAreActive() {
        assertThat(context.getBeanProvider(AuthorizationAdvisor.class).stream())
                .as("@EnableMethodSecurity")
                .isNotEmpty();
        assertThat(context.getBean(RoleHierarchy.class)
                        .getReachableGrantedAuthorities(List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_PROVIDER", "ROLE_CUSTOMER");
    }

    @Test
    void tokensAreCheckedForReservationAudience() {
        assertThat(environment.getProperty("spring.security.oauth2.resourceserver.jwt.audiences"))
                .isEqualTo("reservation-api");
        assertThat(environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri"))
                .endsWith("/realms/reservation");
    }
}
