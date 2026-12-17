package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Integration testi (test piramidinde üst seviye, ADR-0006).
 *
 * <p>Uygulama rastgele bir portta gerçekten ayağa kalkar (Tomcat, sanal thread'ler, Actuator dahil)
 * ve gerçek HTTP istekleri atılır. En gerçekçi ama en yavaş test türüdür.
 * Sadece alt seviyelerin göremediği davranışlar burada test edilir.
 *
 * <p>Adlandırma: integration testleri {@code *IT} ile biter ve {@code src/integrationTest} altında durur.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class InventoryServiceApplicationIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Test
    void healthEndpointIsUp() {
        client.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
    }

    /**
     * Sadece burada test edilebilir: sanal thread'leri Tomcat kullanır.
     * Slice testinde (MockMvc) gerçek bir sunucu olmadığı için istek test thread'inde çalışır.
     */
    @Test
    void requestsAreHandledOnVirtualThreads() {
        client.get()
                .uri("/api/v1/internal/thread-info")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.virtual")
                .isEqualTo(true);
    }

    @Test
    void runsOnJava25() {
        assertThat(Runtime.version().feature()).isEqualTo(25);
    }
}
