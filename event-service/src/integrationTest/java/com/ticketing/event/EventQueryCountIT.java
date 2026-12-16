package com.ticketing.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.platform.test.SqlStatements;
import com.ticketing.platform.test.TicketingKeycloak;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.time.Instant;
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
 * Bir HTTP isteği veritabanına kaç SQL gönderiyor (ADR-0025)? Uçtan uca sayılır: controller, use case, adapter.
 * N+1 sorunu burada görünür: listedeki her etkinlik için ayrı bir sorgu atılsaydı sorgu sayısı sayfa boyutuyla artardı.
 * İleride etkinliğe bağlı veri (koltuklar, kategoriler) geldiğinde bu test, onların tek tek yüklenmesini yakalar.
 *
 * <p>Sayı sunucu thread'inde çalışan SQL'i de kapsar: Hibernate'in istatistikleri ve SQL kaydı JVM'de tektir
 * ({@link SqlStatements}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventQueryCountIT {

    record CreatedEvent(String id) {}

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        TicketingKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    private final String token = TicketingKeycloak.accessToken("orhan");

    @Test
    void listingRunsOneQueryWhateverThePageSize() {
        for (int i = 0; i < 5; i++) {
            create();
        }

        for (int limit : new int[] {1, 5}) {
            SqlStatements sql = SqlStatements.recording(entityManagerFactory);

            client.get()
                    .uri("/api/v1/events?limit={limit}", limit)
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectBody()
                    .jsonPath("$.items.length()")
                    .isEqualTo(limit);

            assertThat(sql.count()).as("limit=%d: %s", limit, sql.statements()).isEqualTo(1);
        }
    }

    /** Oluşturma yalnızca yazar; komut bir kez kilitleyerek okur (ADR-0028), bir kez yazar; okuma tek sorgu. */
    @Test
    void eachRequestSendsOnlyWhatItNeeds() {
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);
        String id = create();
        assertThat(sql.statements()).singleElement().asString().startsWith("insert into event");

        sql = SqlStatements.recording(entityManagerFactory);
        client.post()
                .uri("/api/v1/events/{id}/publish", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        assertThat(sql.statements())
                .satisfiesExactly(
                        select -> assertThat(select).startsWith("select").contains(" for no key update"),
                        update -> assertThat(update).startsWith("update event"));

        sql = SqlStatements.recording(entityManagerFactory);
        client.get()
                .uri("/api/v1/events/{id}", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        assertThat(sql.count()).as("%s", sql.statements()).isEqualTo(1);
    }

    private String create() {
        var body = client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name",
                        "Konser",
                        "venue",
                        "İzmir",
                        "startsAt",
                        Instant.now().plus(Duration.ofDays(5)),
                        "capacity",
                        10))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(CreatedEvent.class)
                .getResponseBody();
        assertThat(body).isNotNull();
        return body.id();
    }
}
