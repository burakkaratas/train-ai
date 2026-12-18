package com.reservation.platform.idempotency;

import com.reservation.platform.security.TestApplication;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * {@code Idempotency-Key} başlığı (ADR-0047), platformun test uygulamasında ({@code ErrorScenarioController}). Anahtarın
 * saklanması veritabanı ister; servislerin {@code IdempotentRequestsIT}'lerinde.
 */
@SpringBootTest(classes = TestApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class IdempotencyKeyIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    private final String orhan = ReservationKeycloak.accessToken("orhan");

    @Test
    void theKeyComesFromTheHeader() {
        post(headers -> headers.set(IdempotencyKey.HEADER, " 5f0c9a2e-8f3b "))
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .isEqualTo("5f0c9a2e-8f3b");
    }

    @Test
    void theHeaderIsRequired() {
        invalid(headers -> {});
    }

    @Test
    void twoKeysAreAmbiguous() {
        invalid(headers -> {
            headers.add(IdempotencyKey.HEADER, "a");
            headers.add(IdempotencyKey.HEADER, "b");
        });
    }

    @ParameterizedTest(name = "Idempotency-Key: [{0}]")
    @ValueSource(strings = {"", "   ", "iki kelime"})
    void malformedKeyIsRejected(String key) {
        invalid(headers -> headers.set(IdempotencyKey.HEADER, key));
    }

    private void invalid(Consumer<HttpHeaders> key) {
        post(key)
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-VAL-0011")
                .jsonPath("$.detail")
                .isEqualTo("Idempotency-Key başlığı gerekli: 1-255 görünür ASCII karakter.");
    }

    private RestTestClient.ResponseSpec post(Consumer<HttpHeaders> key) {
        return client.post()
                .uri("/api/v1/errors/idempotent")
                .headers(headers -> {
                    headers.setBearerAuth(orhan);
                    key.accept(headers);
                })
                .exchange();
    }
}
