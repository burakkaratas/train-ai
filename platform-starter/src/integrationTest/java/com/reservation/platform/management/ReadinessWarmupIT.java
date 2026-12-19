package com.reservation.platform.management;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.TestApplication;
import com.reservation.platform.test.ReservationKeycloak;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Readiness'tan önce ısınma (ADR-0051), gerçek Keycloak'la: servis kendi token'ını alır ve kendi sağlık ucunu o
 * token'la çağırır; token doğrulaması (Keycloak'ın anahtarları) ilk istekten önce yapılmış olur.
 */
@SpringBootTest(
        classes = TestApplication.class,
        webEnvironment = WebEnvironment.RANDOM_PORT,
        // Keycloak'ta bu adla bir gizli istemci var (realm dosyası).
        properties = "spring.application.name=inventory-service")
@AutoConfigureRestTestClient
class ReadinessWarmupIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    ReadinessWarmup warmup;

    @Autowired
    RestTestClient client;

    @Test
    void theServiceWarmsUpWithItsOwnTokenBeforeItIsReady() {
        assertThat(warmup.result()).isEqualTo(new ReadinessWarmup.Result(true, 3, 3, 503, false));
        client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }
}
