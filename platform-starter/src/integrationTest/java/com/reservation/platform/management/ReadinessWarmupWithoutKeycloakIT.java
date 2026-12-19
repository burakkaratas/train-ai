package com.reservation.platform.management;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Keycloak kapalıyken ısınma servisi tutmaz (ADR-0013, ADR-0051): token alınamaz, istekler token'sız atılır, servis
 * hazır olur.
 */
@SpringBootTest(
        classes = TestApplication.class,
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.application.name=inventory-service",
            // Kimsenin dinlemediği port: bağlantı hemen reddedilir.
            "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:1/realms/reservation",
            "spring.security.oauth2.client.registration.reservation-service.client-secret=inventory-service"
        })
@AutoConfigureRestTestClient
class ReadinessWarmupWithoutKeycloakIT {

    @Autowired
    ReadinessWarmup warmup;

    @Autowired
    RestTestClient client;

    @Test
    void withoutKeycloakTheServiceStillBecomesReady() {
        assertThat(warmup.result()).isEqualTo(new ReadinessWarmup.Result(false, 3, 3, 503, false));
        client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }
}
