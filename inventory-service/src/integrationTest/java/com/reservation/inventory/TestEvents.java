package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * IT'lerin ortak hazırlığı, HTTP üzerinden (ADR-0031): etkinlik bir kaynakta açılır, kaynağın her bölümüne fiyat verilir.
 *
 * <p>Test kaynağı: A bölümü 2 sıra (10 + 10), B bölümü 1 sıra (5); 25 slot.
 */
final class TestEvents {

    /** Yanıttan sadece kimlik. Ham {@code Map} yerine tip: -Werror altında unchecked uyarısı vermez. */
    record Created(String id) {}

    static final Map<String, Object> RESOURCE = Map.of(
            "name",
            "Ankara Arena",
            "sections",
            List.of(
                    Map.of("code", "A", "rows", List.of(row("1", 10), row("2", 10))),
                    Map.of("code", "B", "rows", List.of(row("1", 5)))));

    /** Ayakta bölümlü kaynak (ADR-0040): A numaralı (1 sıra, 3 slot), SAHA ayakta, 20 kişilik. */
    static final Map<String, Object> STANDING_RESOURCE = Map.of(
            "name",
            "Açık Hava Sahnesi",
            "sections",
            List.of(Map.of("code", "A", "rows", List.of(row("1", 3))), Map.of("code", "SAHA", "capacity", 20)));

    private TestEvents() {}

    /** Beş gün sonraki, yayınlanmış bir etkinlik, ayakta bölümlü yeni bir kaynakta: A 750 TRY, SAHA 300 TRY. */
    static String publishedWithStanding(RestTestClient client, String token) {
        UUID resource = UUID.fromString(post(client, token, "/api/v1/resources", STANDING_RESOURCE));
        Instant startsAt = Instant.now().plus(Duration.ofDays(5)).truncatedTo(ChronoUnit.SECONDS);
        String event = post(
                client,
                token,
                "/api/v1/events",
                Map.of(
                        "name",
                        "Açık hava konseri",
                        "resourceId",
                        resource,
                        "startsAt",
                        startsAt,
                        "endsAt",
                        startsAt.plus(Duration.ofHours(2)),
                        "prices",
                        List.of(price("A", "750"), price("SAHA", "300"))));
        client.post()
                .uri("/api/v1/events/{id}/publish", event)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        return event;
    }

    private static Map<String, Object> row(String label, int slots) {
        return Map.of("label", label, "slots", slots);
    }

    /** {@code token}'ın sahibi olduğu yeni bir test kaynağı. */
    static UUID resource(RestTestClient client, String token) {
        return UUID.fromString(post(client, token, "/api/v1/resources", RESOURCE));
    }

    /** {@code POST /api/v1/events} gövdesi: A 750 TRY, B 300 TRY. */
    static Map<String, Object> body(String name, UUID resource, Instant startsAt) {
        return Map.of(
                "name",
                name,
                "resourceId",
                resource,
                "startsAt",
                startsAt,
                "endsAt",
                startsAt.plus(Duration.ofHours(2)),
                "prices",
                List.of(price("A", "750"), price("B", "300")));
    }

    private static Map<String, Object> price(String section, String amount) {
        return Map.of("section", section, "amount", new BigDecimal(amount), "currency", "TRY");
    }

    /** Beş gün sonraki bir etkinlik, verilen kaynakta. */
    static String create(RestTestClient client, String token, UUID resource) {
        return post(
                client,
                token,
                "/api/v1/events",
                body("Konser", resource, Instant.now().plus(Duration.ofDays(5)).truncatedTo(ChronoUnit.SECONDS)));
    }

    /** Beş gün sonraki bir etkinlik, kendi yeni kaynağında. */
    static String create(RestTestClient client, String token) {
        return create(client, token, resource(client, token));
    }

    private static String post(RestTestClient client, String token, String uri, Map<String, Object> body) {
        Created created = client.post()
                .uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Created.class)
                .getResponseBody();
        assertThat(created).isNotNull();
        return created.id();
    }
}
