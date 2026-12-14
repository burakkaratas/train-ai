package com.ticketing.event;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Uçtan uca API testi: gerçek sunucu, gerçek JSON, gerçek servis ve bellek içi depo. Bir etkinliğin tüm yaşam döngüsü
 * HTTP üzerinden: oluştur -> yayınla -> ertele -> iptal et.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventApiIT {

    /** Yanıttan sadece ihtiyacımız olan alan. Ham {@code Map} yerine tip: -Werror altında unchecked uyarısı vermez. */
    record CreatedEvent(String id) {}

    @Autowired
    RestTestClient client;

    @Test
    void eventLifecycle() {
        Instant startsAt = Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS);

        var created = client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Konser", "venue", "Ankara Arena", "startsAt", startsAt, "capacity", 500))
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
                .exchange()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("PUBLISHED");

        client.post()
                .uri("/api/v1/events/{id}/reschedule", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("startsAt", startsAt.plus(Duration.ofDays(1))))
                .exchange()
                .expectStatus()
                .isOk();

        client.post()
                .uri("/api/v1/events/{id}/cancel", id)
                .exchange()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("CANCELLED");

        // İş kuralı: iptal edilmiş etkinlik yeniden iptal edilemez -> 409
        client.post()
                .uri("/api/v1/events/{id}/cancel", id)
                .exchange()
                .expectStatus()
                .isEqualTo(409);
    }

    @Test
    void listIsPagedWithCursor() {
        for (int i = 0; i < 3; i++) {
            client.post()
                    .uri("/api/v1/events")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "name",
                            "Etkinlik " + i,
                            "venue",
                            "İzmir",
                            "startsAt",
                            Instant.now().plus(Duration.ofDays(5)),
                            "capacity",
                            10))
                    .exchange()
                    .expectStatus()
                    .isCreated();
        }

        client.get()
                .uri("/api/v1/events?limit=2")
                .exchange()
                .expectBody()
                .jsonPath("$.items.length()")
                .isEqualTo(2)
                .jsonPath("$.next")
                .isNotEmpty();
    }
}
