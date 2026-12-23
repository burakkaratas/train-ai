package com.reservation.gateway;

import com.reservation.platform.test.ReservationKeycloak;
import com.reservation.platform.test.ReservationRedisContextCustomizerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Redis yoksa istek sınırı isteği geçirir (ADR-0077, fail-open): sınır bir korumadır, Redis'in kesintisi API'yi
 * durdurmaz. Sınır 1 olduğu halde istekler geçer; Redis'in devresi beş düşüşten sonra açılır, sonrakiler beklemez.
 *
 * <p>Adres kimsenin dinlemediği bir port: test container'ı bağlanmaz.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            ReservationRedisContextCustomizerFactory.CONTAINER + "=false",
            "spring.data.redis.port=1",
            "reservation.rate-limit.policies.api.limit=1"
        })
@AutoConfigureRestTestClient
class RateLimitWithoutRedisIT {

    static final RecordingBackend BACKEND = RecordingBackend.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("services.inventory-service.url", BACKEND::url);
    }

    @Autowired
    RestTestClient client;

    @AfterAll
    static void stopBackend() {
        BACKEND.stop();
    }

    @Test
    void requestsPassUncounted() {
        String token = ReservationKeycloak.accessToken("ayse");
        for (int i = 0; i < 8; i++) {
            client.get()
                    .uri("/api/v1/events")
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }
}
