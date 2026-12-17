package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Uçtan uca API testi: gerçek sunucu, gerçek JSON, gerçek servis ve PostgreSQL (ADR-0024). Bir etkinliğin tüm yaşam döngüsü
 * HTTP üzerinden: oluştur -> yayınla -> ertele -> iptal et.
 *
 * <p>Token gerçek Keycloak'tan (Testcontainers) gelir ve uygulama onu gerçekten doğrular: imza, issuer, audience
 * (ADR-0013).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventApiIT {

    /** Yanıttan sadece ihtiyacımız olan alan. Ham {@code Map} yerine tip: -Werror altında unchecked uyarısı vermez. */
    record CreatedEvent(String id) {}

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    /** Gerçek Keycloak'tan alınmış token: sağlayıcı orhan. */
    private final String token = ReservationKeycloak.accessToken("orhan");

    @Test
    void eventLifecycle() {
        Instant startsAt = Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS);

        var created = client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(TestEvents.body("Konser", TestEvents.resource(client, token), startsAt))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(CreatedEvent.class);
        String location = String.valueOf(created.getResponseHeaders().getLocation());
        // getResponseBody() Spring 7'de @Nullable: NullAway kontrolsüz kullanımı derlemede durdurdu (ADR-0009).
        var body = created.getResponseBody();
        assertThat(body).isNotNull();
        String id = body.id();
        assertThat(location).endsWith("/api/v1/events/" + id);

        client.post()
                .uri("/api/v1/events/{id}/publish", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("PUBLISHED");

        client.post()
                .uri("/api/v1/events/{id}/reschedule", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("startsAt", startsAt.plus(Duration.ofDays(1))))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();

        client.post()
                .uri("/api/v1/events/{id}/cancel", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("CANCELLED");

        // İş kuralı: iptal edilmiş etkinlik yeniden iptal edilemez -> 409
        client.post()
                .uri("/api/v1/events/{id}/cancel", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(409);
    }

    @Test
    void listIsPagedWithCursor() {
        var resource = TestEvents.resource(client, token);
        for (int i = 0; i < 3; i++) {
            TestEvents.create(client, token, resource);
        }

        client.get()
                .uri("/api/v1/events?limit=2")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectBody()
                .jsonPath("$.items.length()")
                .isEqualTo(2)
                .jsonPath("$.next")
                .isNotEmpty();
    }

    /**
     * Koltuklar yayınlanınca kaynağın düzeninden oluşur (ADR-0031): taslakta yok (409), yayından sonra bölüm bölüm, sıra ve
     * numara sırasıyla, fiyatıyla. Kaynağı ve koltukları müşteri de görür.
     */
    @Test
    void seatsAreCreatedWhenTheEventIsPublished() {
        String id = TestEvents.create(client, token);
        String ayse = ReservationKeycloak.accessToken("ayse");
        client.get()
                .uri("/api/v1/events/{id}/sections/A/seats", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0008");

        client.post()
                .uri("/api/v1/events/{id}/publish", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();

        client.get()
                .uri("/api/v1/events/{id}/sections/A/seats", id)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectBody()
                .jsonPath("$.price.amount")
                .isEqualTo(750.0)
                .jsonPath("$.seats.length()")
                .isEqualTo(20)
                .jsonPath("$.seats[0].row")
                .isEqualTo("1")
                .jsonPath("$.seats[19].row")
                .isEqualTo("2")
                .jsonPath("$.seats[19].number")
                .isEqualTo(10)
                .jsonPath("$.seats[*].status")
                .value(statuses -> assertThat(statuses.toString()).doesNotContain("SOLD"));
        client.get()
                .uri("/api/v1/events/{id}/sections/B/seats", id)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectBody()
                .jsonPath("$.seats.length()")
                .isEqualTo(5);
    }
}
