package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Koltuk tutma, uçtan uca (ADR-0032): gerçek sunucu, Keycloak, PostgreSQL. Aynı akış iki yolda koşar: Redis'le
 * ({@link SeatHoldApiIT}) ve Redis'e ulaşılamazken tabloyla ({@link SeatHoldFallbackIT}). Kullanıcı farkı görmemeli;
 * alt sınıf tutmanın nereye yazıldığını denetler.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(SeatHoldStoreWatch.class)
abstract class AbstractSeatHoldApiIT {

    record Hold(String id, List<String> seatIds, Instant expiresAt) {}

    record Seat(String id, String row, int number, String status) {}

    record Seats(List<Seat> seats) {}

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final String john = ReservationKeycloak.accessToken("john");

    String event;

    /** Tutmanın yazıldığı yer: Redis ya da tablo. */
    abstract void assertStored(String holdId, List<String> seatIds);

    @BeforeEach
    void publishedEvent() {
        event = TestEvents.create(client, orhan);
        client.post()
                .uri("/api/v1/events/{id}/publish", event)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isOk();
    }

    @Test
    void holdListAndRelease() {
        List<String> seats = seatsOfA().stream().map(Seat::id).toList();

        Hold hold = hold(ayse, seats.subList(0, 2));
        assertThat(hold.seatIds()).containsExactlyElementsOf(seats.subList(0, 2));
        assertThat(hold.expiresAt())
                .isBetween(
                        Instant.now().plus(Duration.ofMinutes(9)), Instant.now().plus(Duration.ofMinutes(10)));
        assertStored(hold.id(), hold.seatIds());
        assertThat(statusesOfA().subList(0, 3)).containsExactly("HELD", "HELD", "AVAILABLE");

        // Hepsi ya da hiçbiri: 2. koltuk ayşe'nin; 3. koltuk da tutulmaz.
        client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("seatIds", List.of(seats.get(1), seats.get(2))))
                .headers(headers -> headers.setBearerAuth(john))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0011");
        assertThat(statusesOfA().get(2)).isEqualTo("AVAILABLE");

        // Başkasının tutması yokmuş gibi.
        release(john, hold.id())
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0012");

        release(ayse, hold.id()).expectStatus().isNoContent();
        assertThat(statusesOfA()).containsOnly("AVAILABLE");
        assertThat(hold(john, seats.subList(1, 3)).seatIds()).hasSize(2);
    }

    @Test
    void elevenSeatsAreTooMany() {
        List<String> seats = seatsOfA().stream().map(Seat::id).limit(11).toList();

        client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("seatIds", seats))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-VAL-0021");
    }

    /** 20 istek aynı koltuğa aynı anda, HTTP üzerinden: biri tutar, 19'u 409 alır. */
    @Test
    void twentyRequestsForOneSeatOneWins() throws Exception {
        String seat = seatsOfA().getFirst().id();
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> requests = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                requests.add(pool.submit(() -> {
                    start.await();
                    return client.post()
                            .uri("/api/v1/events/{id}/holds", event)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("seatIds", List.of(seat)))
                            .headers(headers -> headers.setBearerAuth(ayse))
                            .exchange()
                            .returnResult(String.class)
                            .getStatus()
                            .value();
                }));
            }
            start.countDown();
            for (Future<Integer> request : requests) {
                statuses.add(request.get());
            }
        }

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(19);
    }

    /**
     * Depo (Redis) beklenirken veritabanı bağlantısı tutulmaz (ADR-0033): listeleme, tutma ve bırakma. Redis kapalıyken
     * her komut 1 saniye bekler; bağlantı tutulsaydı havuzun hepsi park ederdi.
     */
    @Test
    void noDatabaseConnectionIsHeldWhileTheStoreIsCalled() {
        SeatHoldStoreWatch.reset();

        String seat = seatsOfA().getFirst().id();
        Hold hold = hold(ayse, List.of(seat));
        release(ayse, hold.id()).expectStatus().isNoContent();

        // Listeleme (heldAmong), tutma (hold) ve bırakma (find, release; tabloda tutulduysa yalnızca find).
        assertThat(SeatHoldStoreWatch.calls()).isGreaterThanOrEqualTo(3);
        assertThat(SeatHoldStoreWatch.transactionSeen()).isFalse();
        assertThat(SeatHoldStoreWatch.maxActiveConnections()).isZero();
    }

    Hold hold(String token, List<String> seatIds) {
        Hold hold = client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("seatIds", seatIds))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .value("Location", location -> assertThat(location).contains("/api/v1/events/" + event + "/holds/"))
                .returnResult(Hold.class)
                .getResponseBody();
        assertThat(hold).isNotNull();
        return hold;
    }

    RestTestClient.ResponseSpec release(String token, String holdId) {
        return client.delete()
                .uri("/api/v1/events/{id}/holds/{hold}", event, holdId)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    List<Seat> seatsOfA() {
        Seats seats = client.get()
                .uri("/api/v1/events/{id}/sections/A/seats", event)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Seats.class)
                .getResponseBody();
        assertThat(seats).isNotNull();
        return seats.seats();
    }

    List<String> statusesOfA() {
        return seatsOfA().stream().map(Seat::status).toList();
    }
}
