package com.ticketing.platform.openapi;

import com.ticketing.platform.security.TestApplication;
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
        properties = "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://keycloak.test/realms/ticketing")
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
                .isEqualTo("http://keycloak.test/realms/ticketing/protocol/openid-connect/auth")
                .jsonPath("$.components.securitySchemes.keycloak.flows.authorizationCode.tokenUrl")
                .isEqualTo("http://keycloak.test/realms/ticketing/protocol/openid-connect/token")
                .jsonPath("$.components.securitySchemes.bearer.scheme")
                .isEqualTo("bearer")
                .jsonPath("$.security.length()")
                .isEqualTo(2);
    }

    @Test
    void rolesComeFromPreAuthorizeAndTheHierarchy() {
        docs().jsonPath("$.paths['/api/v1/organizer-area'].get.x-required-roles")
                .isEqualTo(java.util.List.of("ORGANIZER", "ADMIN"))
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
        docs().jsonPath("$.paths['/api/v1/me'].get.parameters").doesNotExist();
    }

    private RestTestClient.BodyContentSpec docs() {
        return client.get().uri("/v3/api-docs").exchange().expectStatus().isOk().expectBody();
    }
}
