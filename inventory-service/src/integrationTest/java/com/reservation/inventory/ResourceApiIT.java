package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.util.List;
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
import tools.jackson.databind.JsonNode;

/**
 * Kaynak listesi (ADR-0097, müşterinin keşfet ekranı): açık kaynaklar imleçle sayfa sayfa, kapatılanlar listede yok,
 * {@code rentable=true} yalnızca kiralama koşulu olanları verir. Gerçek PostgreSQL ve Keycloak ile.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ResourceApiIT {

    record Created(String id) {}

    static final Map<String, Object> ROOM = Map.of(
            "name",
            "Toplantı odası",
            "turnoverMinutes",
            0,
            "rental",
            Map.of(
                    "hourlyPrice", Map.of("amount", new BigDecimal("400"), "currency", "TRY"),
                    "incrementMinutes", 30,
                    "minMinutes", 60,
                    "maxMinutes", 480));

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    private final String orhan = ReservationKeycloak.accessToken("orhan");
    private final String ayse = ReservationKeycloak.accessToken("ayse");

    @Test
    void customersPageThroughOpenResourcesAndClosedOnesDisappear() {
        String hall = define(TestEvents.RESOURCE);
        String room = define(ROOM);
        String closed = define(TestEvents.STANDING_RESOURCE);
        client.post()
                .uri("/api/v1/resources/{id}/close", closed)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isOk();

        JsonNode first = page("/api/v1/resources?limit=1");
        assertThat(first.path("items")).hasSize(1);
        assertThat(first.path("next").isNull())
                .as("ikinci sayfa var: %s", first)
                .isFalse();

        List<String> all = allIds("/api/v1/resources?limit=100", false);
        assertThat(all).contains(hall, room).doesNotContain(closed);

        List<String> rentable = allIds("/api/v1/resources?limit=100&rentable=true", true);
        assertThat(rentable).contains(room).doesNotContain(hall, closed);
    }

    @Test
    void aLimitOutOfRangeIsRejected() {
        client.get()
                .uri("/api/v1/resources?limit=101")
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-VAL-0001");
    }

    /** Sayfaları imleçle sonuna kadar yürür; rentable sayfalarında her ögenin kiralama koşulu olduğunu da denetler. */
    private List<String> allIds(String uri, boolean rentable) {
        List<String> ids = new java.util.ArrayList<>();
        String next = uri;
        while (next != null) {
            JsonNode page = page(next);
            for (JsonNode item : page.path("items")) {
                ids.add(item.path("id").asString());
                if (rentable) {
                    assertThat(item.path("rental").path("incrementMinutes").asInt())
                            .as("kiralanamayan kaynak listede: %s", item)
                            .isPositive();
                }
            }
            next = page.path("next").isNull()
                    ? null
                    : uri + "&after=" + page.path("next").asString();
        }
        return ids;
    }

    private JsonNode page(String uri) {
        JsonNode body = client.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(JsonNode.class)
                .getResponseBody();
        assertThat(body).isNotNull();
        return body;
    }

    private String define(Map<String, Object> body) {
        Created created = client.post()
                .uri("/api/v1/resources")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Created.class)
                .getResponseBody();
        assertThat(created).isNotNull();
        return created.id();
    }
}
