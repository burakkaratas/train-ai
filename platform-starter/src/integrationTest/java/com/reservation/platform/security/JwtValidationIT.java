package com.reservation.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gerçek Keycloak, gerçek token (ADR-0013). Spring'in JwtDecoder'ı imzayı, {@code iss}, {@code aud} ve {@code exp}
 * alanlarını gerçekten denetliyor mu?
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class JwtValidationIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Test
    void validTokenIsAccepted() {
        client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.username")
                .isEqualTo("ayse")
                .jsonPath("$.id")
                .isNotEmpty();
    }

    /** Payload'daki tek bir alan değişirse imza tutmaz: token'ı kimse elle "yükseltemez". */
    @Test
    void tamperedTokenIsRejected() {
        String[] parts = ReservationKeycloak.accessToken("ayse").split("\\.", -1);
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String forged = payload.replace("\"preferred_username\":\"ayse\"", "\"preferred_username\":\"ada\"");
        String token = parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(forged.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    /**
     * İmzası geçerli ama başka bir API için üretilmiş token. Uygulama farklı bir audience beklerse aynı token reddedilir:
     * {@code aud} denetimi gerçekten çalışıyor.
     */
    @Nested
    @SpringBootTest(
            webEnvironment = WebEnvironment.RANDOM_PORT,
            properties = "spring.security.oauth2.resourceserver.jwt.audiences=another-api")
    @AutoConfigureRestTestClient
    class WhenAudienceDoesNotMatch {

        @Autowired
        RestTestClient otherClient;

        @Test
        void validTokenForAnotherApiIsRejected() {
            otherClient
                    .get()
                    .uri("/api/v1/me")
                    .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectHeader()
                    .value("WWW-Authenticate", value -> assertThat(value).contains("invalid_token"));
        }
    }

    /** Keycloak'ın başka bir realm'inden (master) alınmış token: imza anahtarı ve {@code iss} farklı. */
    @Test
    void tokenFromAnotherIssuerIsRejected() {
        client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.masterAdminToken()))
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }
}
