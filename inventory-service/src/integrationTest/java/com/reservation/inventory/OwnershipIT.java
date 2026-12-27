package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
 * Rol ve sahiplik, gerçek kullanıcılarla (ADR-0014). Realm dosyasından: ayse CUSTOMER, orhan ve zeynep PROVIDER,
 * ada ADMIN. Her testte orhan'ın yeni bir etkinliği vardır.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class OwnershipIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    /** orhan'ın kaynağı ve taslak etkinliği. */
    UUID orhansResource = new UUID(0, 0);

    String eventId = "";

    @BeforeEach
    void orhanCreatesAnEvent() {
        orhansResource = TestEvents.resource(client, ReservationKeycloak.accessToken("orhan"));
        eventId = TestEvents.create(client, ReservationKeycloak.accessToken("orhan"), orhansResource);
    }

    @Test
    void customerCannotCreateAnEvent() {
        client.post()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .contentType(MediaType.APPLICATION_JSON)
                .body(TestEvents.body("X", orhansResource, Instant.now().plus(Duration.ofDays(3))))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    /** ADR-0031: başkasının kaynağında etkinlik açılmaz (403); kaynağın oturma planını herkes görür. */
    @Test
    void onlyTheOwnerOpensEventsInAResource() {
        client.post()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("zeynep")))
                .contentType(MediaType.APPLICATION_JSON)
                .body(TestEvents.body("Zeynep", orhansResource, Instant.now().plus(Duration.ofDays(3))))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0007");
        client.post()
                .uri("/api/v1/resources")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .contentType(MediaType.APPLICATION_JSON)
                .body(TestEvents.RESOURCE)
                .exchange()
                .expectStatus()
                .isForbidden();
        client.get()
                .uri("/api/v1/resources/{id}", orhansResource)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectBody()
                .jsonPath("$.slots")
                .isEqualTo(25);
    }

    /** Taslak sadece sahibine görünür: başkası için etkinlik yoktur. */
    @Test
    void draftIsHiddenFromOthers() {
        status("GET", "", "orhan", 200);
        status("GET", "", "zeynep", 404);
        status("GET", "", "ayse", 404);
        status("GET", "", "ada", 200);
        // Göremediği taslağa komut da gönderemez: 403 değil 404, var olduğunu öğrenmez.
        status("POST", "/publish", "zeynep", 404);
    }

    /** Yayınlanınca herkes görür, ama sadece sahibi ve yönetici değiştirir. */
    @Test
    void onlyOwnerAndAdminManageAPublishedEvent() {
        status("POST", "/publish", "orhan", 200);

        status("GET", "", "ayse", 200);
        status("POST", "/cancel", "ayse", 403); // rol yetmez: CUSTOMER
        status("POST", "/cancel", "zeynep", 403); // rol yeter, sahiplik yetmez
        status("POST", "/cancel", "ada", 200); // yönetici sahiplikten muaf
    }

    /**
     * ADR-0098: sağlayıcı paneli. Kapsam token'dan: iki sağlayıcı birbirinin etkinliğini ve kaynağını görmez, istekte
     * başkasının kimliği verilse de. Kendi taslağı ve kapatılmış kaynağı görünür.
     */
    @Test
    void mineListsOnlyTheRequestersOwnEventsAndResources() {
        String zeynepsEvent = TestEvents.create(client, ReservationKeycloak.accessToken("zeynep"));
        UUID closed = TestEvents.resource(client, ReservationKeycloak.accessToken("orhan"));
        client.post()
                .uri("/api/v1/resources/{id}/close", closed)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isOk();

        assertThat(mine("events", "orhan")).contains(eventId).doesNotContain(zeynepsEvent);
        assertThat(mine("events", "zeynep")).contains(zeynepsEvent).doesNotContain(eventId);
        assertThat(mine("events", "ada")).doesNotContain(eventId, zeynepsEvent);
        // En yeni önce: kapatılan kaynak en son tanımlandı.
        assertThat(mine("resources", "orhan"))
                .startsWith(closed.toString())
                .contains(orhansResource.toString())
                .hasSizeGreaterThan(1);
        assertThat(mine("resources", "zeynep")).doesNotContain(orhansResource.toString(), closed.toString());
    }

    private List<String> mine(String path, String username) {
        JsonNode page = client.get()
                .uri("/api/v1/" + path + "?mine=true&limit=100&providerId=11111111-1111-4111-8111-111111111111")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(username)))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(JsonNode.class)
                .getResponseBody();
        assertThat(page).isNotNull();
        return page.path("items")
                .valueStream()
                .map(item -> item.path("id").asString())
                .toList();
    }

    private void status(String method, String suffix, String username, int expected) {
        var request = "GET".equals(method) ? client.get() : client.post();
        request.uri("/api/v1/events/" + eventId + suffix)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(username)))
                .exchange()
                .expectStatus()
                .isEqualTo(expected);
    }
}
