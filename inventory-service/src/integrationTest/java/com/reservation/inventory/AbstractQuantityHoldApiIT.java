package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Havuzdan adet tutma, uçtan uca (ADR-0040): gerçek sunucu, Keycloak, PostgreSQL. Aynı akış iki yolda koşar: Redis'le
 * ({@link QuantityHoldApiIT}) ve Redis'e ulaşılamazken tabloyla ({@link QuantityHoldFallbackIT}). Kullanıcı farkı
 * görmemeli; alt sınıf tutmanın nereye yazıldığını denetler.
 *
 * <p>Etkinliğin kaynağı: A numaralı (3 slot), SAHA ayakta, 20 kişilik ({@link TestEvents#STANDING_RESOURCE}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(SlotHoldStoreWatch.class)
abstract class AbstractQuantityHoldApiIT {

    record Hold(String id, String section, int quantity, Instant expiresAt) {}

    record Availability(String section, int capacity, int available) {}

    record EventView(String resourceId) {}

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcTemplate database;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final String john = ReservationKeycloak.accessToken("john");
    final String booking = ReservationKeycloak.serviceToken("booking-service");

    String event;

    /** Tutmanın yazıldığı yer: Redis ya da tablo. */
    abstract void assertStored(Hold hold);

    @BeforeEach
    void publishedEvent() {
        event = TestEvents.publishedWithStanding(client, orhan);
    }

    @Test
    void holdAvailabilityAndRelease() {
        assertThat(availability()).isEqualTo(new Availability("SAHA", 20, 20));

        Hold hold = hold(ayse, 4);
        assertThat(hold.section()).isEqualTo("SAHA");
        assertThat(hold.quantity()).isEqualTo(4);
        assertThat(hold.expiresAt())
                .isBetween(
                        Instant.now().plus(Duration.ofMinutes(9)), Instant.now().plus(Duration.ofMinutes(10)));
        assertStored(hold);
        assertThat(availability().available()).isEqualTo(16);

        // Başkasının tutması yokmuş gibi.
        release(john, hold.id())
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0012");

        release(ayse, hold.id()).expectStatus().isNoContent();
        assertThat(availability().available()).isEqualTo(20);
    }

    /** Hepsi ya da hiçbiri: 10 + 9 tutulduktan sonra 2 yer istenirse hiçbiri tutulmaz, 1 yer kalır. */
    @Test
    void notEnoughPlacesHoldsNothing() {
        hold(ayse, 10);
        hold(john, 9);

        attempt(ayse, 2)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0017")
                .jsonPath("$.detail")
                .isEqualTo("Bölümde yeterli boş yer yok: 2 istendi, 1 boş.");
        assertThat(availability().available()).isOne();
        hold(ayse, 1);
        assertThat(availability().available()).isZero();
    }

    @Test
    void theRulesOfTheRequest() {
        expectError(attempt(ayse, 11), 400, "INV-VAL-0032");
        expectError(attempt(ayse, 0), 400, "INV-VAL-0032");
        expectError(attemptIn("A", ayse, 1), 409, "INV-BUS-0016");
        expectError(attemptIn("YOK", ayse, 1), 400, "INV-VAL-0013");
        expectError(
                client.get()
                        .uri("/api/v1/events/{id}/sections/SAHA/slots", event)
                        .headers(headers -> headers.setBearerAuth(ayse))
                        .exchange(),
                409,
                "INV-BUS-0018");
    }

    /** 30 istek, 20 kişilik havuza, birer yer, aynı anda, HTTP üzerinden: tam 20'si tutar, 10'u 409 alır. */
    @Test
    void thirtyRequestsForTwentyPlacesTwentyWin() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> requests = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                requests.add(pool.submit(() -> {
                    start.await();
                    return attempt(ayse, 1)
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

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(20);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(10);
        assertThat(availability().available()).isZero();
    }

    /** Depo (Redis) beklenirken veritabanı bağlantısı tutulmaz (ADR-0033): boş yer, tutma ve bırakma. */
    @Test
    void noDatabaseConnectionIsHeldWhileTheStoreIsCalled() {
        SlotHoldStoreWatch.reset();

        availability();
        Hold hold = hold(ayse, 2);
        release(ayse, hold.id()).expectStatus().isNoContent();

        assertThat(SlotHoldStoreWatch.calls()).isGreaterThanOrEqualTo(3);
        assertThat(SlotHoldStoreWatch.transactionSeen()).isFalse();
        assertThat(SlotHoldStoreWatch.maxActiveConnections()).isZero();
    }

    /** Kaynağın planı ayakta bölümü gösterir: sırası yok, kapasitesi var. */
    @Test
    void theResourceShowsTheStandingSection() {
        EventView view = client.get()
                .uri("/api/v1/events/{id}", event)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(EventView.class)
                .getResponseBody();
        assertThat(view).isNotNull();
        client.get()
                .uri("/api/v1/resources/{id}", view.resourceId())
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.slots")
                .isEqualTo(3)
                .jsonPath("$.capacity")
                .isEqualTo(23)
                .jsonPath("$.sections[1].code")
                .isEqualTo("SAHA")
                .jsonPath("$.sections[1].standing")
                .isEqualTo(true)
                .jsonPath("$.sections[1].capacity")
                .isEqualTo(20)
                .jsonPath("$.sections[1].rows")
                .isEmpty();
    }

    /**
     * Satış onayı (ADR-0042): booking-service'in kendi token'ıyla, Ayşe adına. Satılan yerler havuza dönmez; ikinci
     * onay aynı gövdeyi alır, satılan iki kez artmaz.
     */
    @Test
    void theBookingServiceSellsAHoldOnce() {
        Hold hold = hold(ayse, 4);

        byte[] first = confirm(booking, hold.id(), ReservationKeycloak.subject(ayse))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.holdId")
                .isEqualTo(hold.id())
                .jsonPath("$.quantity")
                .isEqualTo(4)
                .jsonPath("$.price.amount")
                .isEqualTo(1200.0)
                .jsonPath("$.soldBy")
                .isEqualTo("booking-service")
                .returnResult()
                .getResponseBody();
        String again = confirm(booking, hold.id(), ReservationKeycloak.subject(ayse))
                .expectStatus()
                .isOk()
                .returnResult(String.class)
                .getResponseBody();

        assertThat(first).isNotNull();
        assertThat(again).isEqualTo(new String(first, StandardCharsets.UTF_8));
        assertThat(availability().available()).isEqualTo(16);
        assertThat(soldInPool()).isEqualTo(4);
        expectError(release(ayse, hold.id()), 404, "INV-BUS-0012");
    }

    /** Kullanıcı satamaz; servis başkasının adına satamaz; gövdesiz onay 400. */
    @Test
    void onlyAServiceSellsAndOnlyForTheHolder() {
        Hold hold = hold(ayse, 2);

        expectError(confirm(ayse, hold.id(), ReservationKeycloak.subject(ayse)), 403, "PLT-SEC-0002");
        expectError(confirm(booking, hold.id(), ReservationKeycloak.subject(john)), 404, "INV-BUS-0012");
        expectError(
                client.post()
                        .uri("/api/v1/events/{id}/sections/SAHA/holds/{hold}/confirm", event, hold.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of())
                        .headers(headers -> headers.setBearerAuth(booking))
                        .exchange(),
                400,
                "PLT-VAL-0001");
        assertThat(soldInPool()).isZero();
    }

    /** Aynı tutmanın 10 onayı aynı anda (ağ tekrarları): hepsi 200 ve aynı gövde, tek satış, satılan bir kez artar. */
    @Test
    void concurrentConfirmationsSellOnce() throws Exception {
        Hold hold = hold(ayse, 3);
        UUID holder = ReservationKeycloak.subject(ayse);
        CountDownLatch start = new CountDownLatch(1);
        List<String> bodies = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> requests = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                requests.add(pool.submit(() -> {
                    start.await();
                    return confirm(booking, hold.id(), holder)
                            .expectStatus()
                            .isOk()
                            .returnResult(String.class)
                            .getResponseBody();
                }));
            }
            start.countDown();
            for (Future<String> request : requests) {
                bodies.add(request.get());
            }
        }

        assertThat(bodies).hasSize(10).containsOnly(bodies.getFirst());
        assertThat(soldInPool()).isEqualTo(3);
        assertThat(database.queryForObject(
                        "select count(*) from sale where hold_id = ?", Integer.class, UUID.fromString(hold.id())))
                .isOne();
    }

    /** Teklif (ADR-0046): bölüm fiyatı × adet (300 TRY × 4), yazmadan; başkasının adına ve satılmış tutma "yok". */
    @Test
    void theBookingServiceQuotesAHold() {
        Hold hold = hold(ayse, 4);
        UUID holder = ReservationKeycloak.subject(ayse);

        quote(booking, hold.id(), holder)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.price.amount")
                .isEqualTo(1200.0)
                .jsonPath("$.expiresAt")
                .isEqualTo(hold.expiresAt().toString());
        expectError(quote(ayse, hold.id(), holder), 403, "PLT-SEC-0002");
        expectError(quote(booking, hold.id(), ReservationKeycloak.subject(john)), 404, "INV-BUS-0012");
        assertThat(soldInPool()).isZero();

        confirm(booking, hold.id(), holder).expectStatus().isOk();
        expectError(quote(booking, hold.id(), holder), 404, "INV-BUS-0012");
    }

    RestTestClient.ResponseSpec quote(String token, String holdId, UUID holder) {
        return client.get()
                .uri("/api/v1/events/{id}/sections/SAHA/holds/{hold}?holderId={holder}", event, holdId, holder)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    RestTestClient.ResponseSpec confirm(String token, String holdId, UUID holder) {
        return client.post()
                .uri("/api/v1/events/{id}/sections/SAHA/holds/{hold}/confirm", event, holdId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("holderId", holder))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    int soldInPool() {
        Integer sold = database.queryForObject(
                "select sold from event_pool where event_id = ? and section = 'SAHA'",
                Integer.class,
                UUID.fromString(event));
        return sold == null ? 0 : sold;
    }

    Hold hold(String token, int quantity) {
        Hold hold = attempt(token, quantity)
                .expectStatus()
                .isCreated()
                .expectHeader()
                .value(
                        "Location",
                        location -> assertThat(location).contains("/api/v1/events/" + event + "/sections/SAHA/holds/"))
                .returnResult(Hold.class)
                .getResponseBody();
        assertThat(hold).isNotNull();
        return hold;
    }

    RestTestClient.ResponseSpec attempt(String token, int quantity) {
        return attemptIn("SAHA", token, quantity);
    }

    RestTestClient.ResponseSpec attemptIn(String section, String token, int quantity) {
        return client.post()
                .uri("/api/v1/events/{id}/sections/{section}/holds", event, section)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("quantity", quantity))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    RestTestClient.ResponseSpec release(String token, String holdId) {
        return client.delete()
                .uri("/api/v1/events/{id}/sections/SAHA/holds/{hold}", event, holdId)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    Availability availability() {
        Availability availability = client.get()
                .uri("/api/v1/events/{id}/sections/SAHA/availability", event)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Availability.class)
                .getResponseBody();
        assertThat(availability).isNotNull();
        return availability;
    }

    static void expectError(RestTestClient.ResponseSpec response, int status, String code) {
        response.expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }
}
