package com.ticketing.event;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Uygulamayı rastgele bir portta gerçekten ayağa kaldırır ve gerçek HTTP istekleri atar.
 *
 * <p>YENİ (Framework 7): {@link RestTestClient}. Eskiden ya MockMvc (sunucusuz) ya da TestRestTemplate
 * (Boot 4.2'de deprecated) kullanılırdı. RestTestClient ikisini de tek bir akıcı API ile kapsar.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventServiceApplicationTest {

    @Autowired
    RestTestClient client;

    @Test
    void healthEndpointIsUp() {
        client.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void requestsAreHandledOnVirtualThreads() {
        var body = client.get().uri("/internal/thread-info")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(body).contains("\"virtual\":true");
    }

    @Test
    void runsOnJava25() {
        assertThat(Runtime.version().feature()).isEqualTo(25);
    }
}
