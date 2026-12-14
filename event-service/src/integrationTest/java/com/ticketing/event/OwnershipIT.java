package com.ticketing.event;

import com.ticketing.platform.test.TicketingKeycloak;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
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

/**
 * Rol ve sahiplik, gerçek kullanıcılarla (ADR-0014). Realm dosyasından: ayse CUSTOMER, orhan ve zeynep ORGANIZER,
 * ada ADMIN. Her testte orhan'ın yeni bir etkinliği vardır.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class OwnershipIT {

    record CreatedEvent(String id, String organizerId) {}

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        TicketingKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    /** orhan'ın taslak etkinliği. */
    String eventId = "";

    @BeforeEach
    void orhanCreatesAnEvent() {
        var body = client.post()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth(TicketingKeycloak.accessToken("orhan")))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name",
                        "Konser",
                        "venue",
                        "Ankara Arena",
                        "startsAt",
                        Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS),
                        "capacity",
                        500))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(CreatedEvent.class)
                .getResponseBody();
        if (body == null) {
            throw new IllegalStateException("yanıt gövdesi boş");
        }
        eventId = body.id();
    }

    @Test
    void customerCannotCreateAnEvent() {
        client.post()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth(TicketingKeycloak.accessToken("ayse")))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name", "X", "venue", "Y", "startsAt", Instant.now().plus(Duration.ofDays(3)), "capacity", 1))
                .exchange()
                .expectStatus()
                .isForbidden();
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

    private void status(String method, String suffix, String username, int expected) {
        var request = "GET".equals(method) ? client.get() : client.post();
        request.uri("/api/v1/events/" + eventId + suffix)
                .headers(headers -> headers.setBearerAuth(TicketingKeycloak.accessToken(username)))
                .exchange()
                .expectStatus()
                .isEqualTo(expected);
    }
}
