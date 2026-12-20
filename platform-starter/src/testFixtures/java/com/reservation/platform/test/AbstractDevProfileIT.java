package com.reservation.platform.test;

import org.junit.jupiter.api.Test;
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
 * Servis {@code dev} profiliyle (ADR-0045): API belgesi açık, actuator'da geliştirmeye yarayan uçlar token'la açık,
 * belleğin dökümü kapalı. Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class DevProfileIT extends AbstractDevProfileIT {}
 * }</pre>
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("dev")
public abstract class AbstractDevProfileIT {

    @Autowired
    protected RestTestClient client;

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Test
    void theApiDocumentNeedsNoToken() {
        client.get().uri("/v3/api-docs").exchange().expectStatus().isOk();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/scheduledtasks", "/actuator/loggers", "/actuator/env", "/actuator/configprops"})
    void developmentEndpointsNeedAToken(String path) {
        client.get().uri(path).exchange().expectStatus().isUnauthorized();
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isOk();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/heapdump", "/actuator/threaddump"})
    void memoryAndThreadDumpsAreNotExposed(String path) {
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isNotFound();
    }
}
