package com.reservation.platform.security;

import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gerçek Keycloak rolleri ve hiyerarşi (ADR-0014): {@code ADMIN > PROVIDER > CUSTOMER}. Kullanıcıların rolleri
 * realm dosyasından gelir: ayse CUSTOMER, orhan PROVIDER, ada ADMIN.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class RoleAuthorizationIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @ParameterizedTest(name = "{0} -> {1}: {2}")
    @CsvSource({
        "ayse,  customer-area,  200",
        "ayse,  provider-area, 403",
        "ayse,  admin-area,     403",
        "orhan, customer-area,  200",
        "orhan, provider-area, 200",
        "orhan, admin-area,     403",
        "ada,   customer-area,  200",
        "ada,   provider-area, 200",
        "ada,   admin-area,     200",
    })
    void rolesAndHierarchy(String username, String area, int expectedStatus) {
        client.get()
                .uri("/api/v1/" + area)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(username)))
                .exchange()
                .expectStatus()
                .isEqualTo(expectedStatus);
    }

    @Test
    void authenticatedUserComesFromTheToken() {
        client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.username")
                .isEqualTo("orhan")
                .jsonPath("$.roles")
                .isEqualTo(List.of("PROVIDER"))
                .jsonPath("$.id")
                .isNotEmpty();
    }
}
