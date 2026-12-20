package com.reservation.platform.test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Servis {@code prod} profiliyle (ADR-0045): API belgesi ve Swagger UI yok, actuator'da yalnızca {@code health} ve
 * {@code info}. Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class ProdProfileIT extends AbstractProdProfileIT {}
 * }</pre>
 *
 * <p>Token'sız istek 401 alır, token'lı istek 404: yol, kimliği doğrulanmış istemci için bile yoktur. Parolaları
 * Testcontainers verir (ortamdan geliyormuş gibi); {@code prod}'da varsayılan parola yoktur.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("prod")
public abstract class AbstractProdProfileIT {

    @Autowired
    protected RestTestClient client;

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html"})
    void thereIsNoApiDocument(String path) {
        client.get().uri(path).exchange().expectStatus().isUnauthorized();
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/info"})
    void healthAndInfoNeedNoToken(String path) {
        client.get().uri(path).exchange().expectStatus().isOk();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/scheduledtasks", "/actuator/loggers", "/actuator/env", "/actuator/heapdump"})
    void otherActuatorEndpointsAreNotExposed(String path) {
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isNotFound();
    }
}
