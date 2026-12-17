package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import com.reservation.platform.test.SqlStatements;
import jakarta.persistence.EntityManagerFactory;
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

/**
 * Bir HTTP isteği veritabanına kaç SQL gönderiyor (ADR-0025)? Uçtan uca sayılır: controller, use case, adapter.
 * N+1 sorunu burada görünür: listedeki her etkinlik için ayrı bir sorgu atılsaydı sorgu sayısı sayfa boyutuyla artardı.
 * Etkinliğe bağlı veri (fiyatlar, koltuklar, ADR-0031) tek tek yüklenseydi bu test yakalardı.
 *
 * <p>Sayı sunucu thread'inde çalışan SQL'i de kapsar: Hibernate'in istatistikleri ve SQL kaydı JVM'de tektir
 * ({@link SqlStatements}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventQueryCountIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    private final String token = ReservationKeycloak.accessToken("orhan");

    /**
     * Liste iki sorgu, sayfa boyutu ne olursa olsun: etkinlikler, sonra sayfadaki tüm etkinliklerin fiyatları tek
     * sorguda ({@code @BatchSize}, ADR-0031). Fiyatlar etkinlik başına ayrı okunsaydı 1 + limit sorgu olurdu (N+1).
     */
    @Test
    void listingRunsTwoQueriesWhateverThePageSize() {
        var resource = TestEvents.resource(client, token);
        for (int i = 0; i < 5; i++) {
            TestEvents.create(client, token, resource);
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

            assertThat(sql.statements())
                    .as("limit=%d", limit)
                    .satisfiesExactly(
                            events -> assertThat(events).contains("from event "),
                            prices -> assertThat(prices).contains("from event_price "));
        }
    }

    /**
     * Her istek yalnızca gerekeni gönderir:
     *
     * <ul>
     *   <li>Oluşturma: kaynağı okur (kaynak, sıraları), etkinliği ve bölüm başına fiyatı yazar.
     *   <li>Yayınlama: bir kez kilitleyerek okur (ADR-0028), fiyatları okur, bir kez yazar; kaynağı okur (hazırlık
     *       süresi, ADR-0036; sıraları da gelir, kaynak tek parça okunur); koltuklar tek bir {@code INSERT ... SELECT}
     *       (25 koltuk, bir cümle). Kaynağı kaplayan {@code INSERT} burada yok: {@code JdbcClient} ile gider,
     *       Hibernate'in kaydedicisi yalnızca kendi cümlelerini görür.
     *   <li>Okuma: etkinlik ve fiyatları.
     * </ul>
     */
    @Test
    void eachRequestSendsOnlyWhatItNeeds() {
        var resource = TestEvents.resource(client, token);

        SqlStatements sql = SqlStatements.recording(entityManagerFactory);
        String id = TestEvents.create(client, token, resource);
        assertThat(sql.statements())
                .satisfiesExactly(
                        resourceRow -> assertThat(resourceRow).contains("from resource "),
                        rows -> assertThat(rows).contains("from resource_row "),
                        event -> assertThat(event).startsWith("insert into event "),
                        price -> assertThat(price).startsWith("insert into event_price "),
                        price -> assertThat(price).startsWith("insert into event_price "));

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
                        prices -> assertThat(prices).contains("from event_price "),
                        update -> assertThat(update).startsWith("update event "),
                        resourceRow -> assertThat(resourceRow).contains("from resource "),
                        rows -> assertThat(rows).contains("from resource_row "),
                        seats -> assertThat(seats).startsWith("insert into event_seat "));

        sql = SqlStatements.recording(entityManagerFactory);
        client.get()
                .uri("/api/v1/events/{id}", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        assertThat(sql.count()).as("%s", sql.statements()).isEqualTo(2);

        sql = SqlStatements.recording(entityManagerFactory);
        client.get()
                .uri("/api/v1/events/{id}/sections/A/seats", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        assertThat(sql.statements())
                .as("20 koltuk, tek sorgu")
                .satisfiesExactly(
                        event -> assertThat(event).contains("from event "),
                        prices -> assertThat(prices).contains("from event_price "),
                        seats -> assertThat(seats).contains("from event_seat "));
    }

    /** Kaynak: bir satır kaynağa, sıra başına bir satır; koltuk başına satır yok (25 koltuk, 3 sıra). */
    @Test
    void definingAResourceWritesOneRowPerSeatRow() {
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        TestEvents.resource(client, token);

        assertThat(sql.statements())
                .satisfiesExactly(
                        resource -> assertThat(resource).startsWith("insert into resource "),
                        row -> assertThat(row).startsWith("insert into resource_row "),
                        row -> assertThat(row).startsWith("insert into resource_row "),
                        row -> assertThat(row).startsWith("insert into resource_row "));
    }

    record Seat(String id) {}

    record Seats(List<Seat> seats) {}

    record Hold(String id) {}

    /**
     * Koltuk tutma (ADR-0032): etkinlik, fiyatları ve istenen koltuklar; tutmanın kendisi Redis'te, tabloya yazılmaz.
     * Bırakma: etkinlik ve fiyatları; tutma Redis'te bulunur ve silinir.
     */
    @Test
    void holdingReadsTheSeatsAndWritesNothingToTheDatabase() {
        String id = TestEvents.create(client, token);
        client.post()
                .uri("/api/v1/events/{id}/publish", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        Seats seats = client.get()
                .uri("/api/v1/events/{id}/sections/A/seats", id)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .returnResult(Seats.class)
                .getResponseBody();
        assertThat(seats).isNotNull();

        SqlStatements sql = SqlStatements.recording(entityManagerFactory);
        Hold hold = client.post()
                .uri("/api/v1/events/{id}/holds", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "seatIds",
                        List.of(seats.seats().get(0).id(), seats.seats().get(1).id())))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Hold.class)
                .getResponseBody();
        assertThat(hold).isNotNull();
        assertThat(sql.statements())
                .satisfiesExactly(
                        event -> assertThat(event).contains("from event "),
                        prices -> assertThat(prices).contains("from event_price "),
                        found -> assertThat(found).contains("from event_seat "));

        sql = SqlStatements.recording(entityManagerFactory);
        client.delete()
                .uri("/api/v1/events/{id}/holds/{hold}", id, hold.id())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(sql.statements())
                .satisfiesExactly(
                        event -> assertThat(event).contains("from event "),
                        prices -> assertThat(prices).contains("from event_price "));
    }
}
