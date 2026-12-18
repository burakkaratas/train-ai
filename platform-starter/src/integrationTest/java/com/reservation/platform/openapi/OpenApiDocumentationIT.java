package com.reservation.platform.openapi;

import com.reservation.platform.security.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Kütüphanenin ürettiği belge: güvenlik şemaları, roller ve gizlenen parametre (ADR-0015). Keycloak gerekmez. */
@SpringBootTest(
        classes = TestApplication.class,
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://keycloak.test/realms/reservation",
            // Belge yalnızca dev ve test profilinde açık (ADR-0045); testler profil kullanmaz, belgeyi açıkça açar.
            "springdoc.api-docs.enabled=true",
            "springdoc.swagger-ui.enabled=true"
        })
@AutoConfigureRestTestClient
class OpenApiDocumentationIT {

    @Autowired
    RestTestClient client;

    @Test
    void documentDescribesKeycloakLoginAndBearerAlternative() {
        docs().jsonPath("$.openapi")
                .isEqualTo("3.1.0")
                .jsonPath("$.servers[0].url")
                .isEqualTo("/")
                .jsonPath("$.components.securitySchemes.keycloak.type")
                .isEqualTo("oauth2")
                // Adresler issuer'dan türetilir; ortam değişince belge de değişir.
                .jsonPath("$.components.securitySchemes.keycloak.flows.authorizationCode.authorizationUrl")
                .isEqualTo("http://keycloak.test/realms/reservation/protocol/openid-connect/auth")
                .jsonPath("$.components.securitySchemes.keycloak.flows.authorizationCode.tokenUrl")
                .isEqualTo("http://keycloak.test/realms/reservation/protocol/openid-connect/token")
                .jsonPath("$.components.securitySchemes.bearer.scheme")
                .isEqualTo("bearer")
                .jsonPath("$.security.length()")
                .isEqualTo(2);
    }

    @Test
    void rolesComeFromPreAuthorizeAndTheHierarchy() {
        docs().jsonPath("$.paths['/api/v1/provider-area'].get.x-required-roles")
                .isEqualTo(java.util.List.of("PROVIDER", "ADMIN"))
                .jsonPath("$.paths['/api/v1/admin-area'].get.x-required-roles")
                .isEqualTo(java.util.List.of("ADMIN"))
                .jsonPath("$.paths['/api/v1/customer-area'].get.responses.401")
                .exists()
                .jsonPath("$.paths['/api/v1/customer-area'].get.responses.403")
                .exists();
    }

    @Test
    void authenticatedUserIsNotARequestParameter() {
        // Controller metodunda parametre ama istemci göndermez: token'dan doldurulur.
        docs().jsonPath("$.paths['/api/v1/me'].get.parameters")
                .doesNotExist()
                .jsonPath("$.paths['/api/v1/service-area'].get.parameters")
                .doesNotExist();
    }

    /** ADR-0016: hata yanıtlarının gövdesi ProblemDetail; şema errorCode ve traceId alanlarını bilir. */
    @Test
    void errorResponsesShowTheProblemDetailSchema() {
        docs().jsonPath("$.paths['/api/v1/customer-area'].get.responses.401.content['application/problem+json'].schema"
                        + ".$ref")
                .isEqualTo("#/components/schemas/ProblemDetail")
                .jsonPath("$.paths['/api/v1/errors/validation'].get.responses.403.content['application/problem+json']")
                .exists()
                .jsonPath("$.components.schemas.ProblemDetail.required")
                .isEqualTo(java.util.List.of("detail", "errorCode", "status", "title"))
                .jsonPath("$.components.schemas.ProblemDetail.properties.traceId.type")
                .isEqualTo("string")
                .jsonPath("$.components.schemas.ProblemDetail.properties.errors.items.properties.field")
                .exists();
    }

    /** ADR-0047: tekrarlanabilir işlemde zorunlu başlık, 409 ve 422; anahtarın kendisi gövde parametresi değil. */
    @Test
    void idempotentOperationsRequireTheKeyHeader() {
        docs().jsonPath("$.paths['/api/v1/errors/idempotent'].post.parameters[0].name")
                .isEqualTo("Idempotency-Key")
                .jsonPath("$.paths['/api/v1/errors/idempotent'].post.parameters[0].in")
                .isEqualTo("header")
                .jsonPath("$.paths['/api/v1/errors/idempotent'].post.parameters[0].required")
                .isEqualTo(true)
                .jsonPath("$.paths['/api/v1/errors/idempotent'].post.parameters.length()")
                .isEqualTo(1)
                .jsonPath("$.paths['/api/v1/errors/idempotent'].post.requestBody")
                .doesNotExist()
                .jsonPath("$.paths['/api/v1/errors/idempotent'].post.responses.409")
                .exists()
                .jsonPath("$.paths['/api/v1/errors/idempotent'].post.responses.422")
                .exists();
    }

    private RestTestClient.BodyContentSpec docs() {
        return client.get().uri("/v3/api-docs").exchange().expectStatus().isOk().expectBody();
    }
}
