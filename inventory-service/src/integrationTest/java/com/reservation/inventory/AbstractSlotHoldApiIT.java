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
 * Slot tutma, uçtan uca (ADR-0032): gerçek sunucu, Keycloak, PostgreSQL. Aynı akış iki yolda koşar: Redis'le
 * ({@link SlotHoldApiIT}) ve Redis'e ulaşılamazken tabloyla ({@link SlotHoldFallbackIT}). Kullanıcı farkı görmemeli;
 * alt sınıf tutmanın nereye yazıldığını denetler.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(SlotHoldStoreWatch.class)
abstract class AbstractSlotHoldApiIT {

    record Hold(String id, List<String> slotIds, Instant expiresAt) {}

    record Slot(String id, String row, int number, String status) {}

    record Slots(List<Slot> slots) {}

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
    abstract void assertStored(String holdId, List<String> slotIds);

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
        List<String> slots = slotsOfA().stream().map(Slot::id).toList();

        Hold hold = hold(ayse, slots.subList(0, 2));
        assertThat(hold.slotIds()).containsExactlyElementsOf(slots.subList(0, 2));
        assertThat(hold.expiresAt())
                .isBetween(
                        Instant.now().plus(Duration.ofMinutes(9)), Instant.now().plus(Duration.ofMinutes(10)));
        assertStored(hold.id(), hold.slotIds());
        assertThat(statusesOfA().subList(0, 3)).containsExactly("HELD", "HELD", "AVAILABLE");

        // Hepsi ya da hiçbiri: 2. slot ayşe'nin; 3. slot da tutulmaz.
        client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("slotIds", List.of(slots.get(1), slots.get(2))))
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
        assertThat(hold(john, slots.subList(1, 3)).slotIds()).hasSize(2);
    }

    @Test
    void elevenSlotsAreTooMany() {
        List<String> slots = slotsOfA().stream().map(Slot::id).limit(11).toList();

        client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("slotIds", slots))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-VAL-0021");
    }

    /** 20 istek aynı slota aynı anda, HTTP üzerinden: biri tutar, 19'u 409 alır. */
    @Test
    void twentyRequestsForOneSlotOneWins() throws Exception {
        String slot = slotsOfA().getFirst().id();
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
                            .body(Map.of("slotIds", List.of(slot)))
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
        SlotHoldStoreWatch.reset();

        String slot = slotsOfA().getFirst().id();
        Hold hold = hold(ayse, List.of(slot));
        release(ayse, hold.id()).expectStatus().isNoContent();

        // Listeleme (heldAmong), tutma (hold) ve bırakma (find, release; tabloda tutulduysa yalnızca find).
        assertThat(SlotHoldStoreWatch.calls()).isGreaterThanOrEqualTo(3);
        assertThat(SlotHoldStoreWatch.transactionSeen()).isFalse();
        assertThat(SlotHoldStoreWatch.maxActiveConnections()).isZero();
    }

    Hold hold(String token, List<String> slotIds) {
        Hold hold = client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("slotIds", slotIds))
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

    List<Slot> slotsOfA() {
        Slots slots = client.get()
                .uri("/api/v1/events/{id}/sections/A/slots", event)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Slots.class)
                .getResponseBody();
        assertThat(slots).isNotNull();
        return slots.slots();
    }

    List<String> statusesOfA() {
        return slotsOfA().stream().map(Slot::status).toList();
    }
}
