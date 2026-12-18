package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Doğrudan aralık tutması (ADR-0037), gerçek PostgreSQL'de, HTTP üzerinden: tutma, fiyat, kesişme (tutma ve etkinlik),
 * süresi geçen tutmanın yerine yazma, bırakma, aynı aralığa aynı anda gelen istekler ve zamanlanmış temizlik.
 *
 * <p>Temizlik aralığı bu testte 200 ms: zamanlanmış iş gerçekten çalışıyor mu, görülsün. Diğer testler süresi geçen
 * tutmayı elle yaratır; iş onu arada silse de sonuç aynı (yazan önce siler).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "inventory.hold.purge-interval=200ms")
@AutoConfigureRestTestClient
class RangeHoldApiIT {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcTemplate jdbc;

    private final String orhan = ReservationKeycloak.accessToken("orhan");
    private final String ayse = ReservationKeycloak.accessToken("ayse");
    private final String john = ReservationKeycloak.accessToken("john");
    private final String ada = ReservationKeycloak.accessToken("ada");
    private final String booking = ReservationKeycloak.serviceToken("booking-service");
    private final ExecutorService requests = Executors.newFixedThreadPool(20);

    /** Beş gün sonra, tam saat (UTC): 30 dakikalık adıma hizalı. */
    private final Instant day = Instant.now().plus(Duration.ofDays(5)).truncatedTo(ChronoUnit.DAYS);

    @AfterEach
    void stopRequests() {
        requests.shutdownNow();
    }

    /** 30 dakikalık adım, 1-8 saat, saati 400 TRY, 15 dakika hazırlık; slot yok. */
    private static Map<String, Object> roomBody(List<Map<String, Object>> sections) {
        return Map.of(
                "name",
                "Toplantı odası",
                "turnoverMinutes",
                15,
                "sections",
                sections,
                "rental",
                Map.of(
                        "hourlyPrice",
                        Map.of("amount", new BigDecimal("400"), "currency", "TRY"),
                        "incrementMinutes",
                        30,
                        "minMinutes",
                        60,
                        "maxMinutes",
                        480));
    }

    private UUID room() {
        return define(roomBody(List.of()));
    }

    private UUID define(Map<String, Object> body) {
        var created = client.post()
                .uri("/api/v1/resources")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TestEvents.Created.class)
                .getResponseBody();
        assertThat(created).isNotNull();
        return UUID.fromString(created.id());
    }

    private Instant at(double hours) {
        return day.plus(Duration.ofMinutes(Math.round(hours * 60)));
    }

    private RestTestClient.ResponseSpec hold(UUID resource, double from, double to, String token) {
        return client.post()
                .uri("/api/v1/resources/{id}/holds", resource)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("from", at(from), "to", at(to)))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private String holdId(UUID resource, double from, double to, String token) {
        var created = hold(resource, from, to, token)
                .expectStatus()
                .isCreated()
                .returnResult(TestEvents.Created.class)
                .getResponseBody();
        assertThat(created).isNotNull();
        return created.id();
    }

    private RestTestClient.ResponseSpec release(UUID resource, String hold, String token) {
        return client.delete()
                .uri("/api/v1/resources/{id}/holds/{hold}", resource, hold)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private void expire(String hold) {
        jdbc.update(
                "update resource_occupancy set expires_at = now() - interval '1 second' where hold_id = ?::uuid", hold);
    }

    @Test
    void aHoldIsCreatedPricedAndShownInTheSchedule() {
        UUID room = room();
        client.get()
                .uri("/api/v1/resources/{id}", room)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.rental.incrementMinutes")
                .isEqualTo(30)
                .jsonPath("$.rental.hourlyPrice.amount")
                .isEqualTo(400.0);

        hold(room, 14, 16.5, ayse)
                .expectStatus()
                .isCreated()
                .expectHeader()
                .value("Location", location -> assertThat(location).contains("/api/v1/resources/" + room + "/holds/"))
                .expectBody()
                .jsonPath("$.price.amount")
                .isEqualTo(1000.0)
                .jsonPath("$.price.currency")
                .isEqualTo("TRY")
                .jsonPath("$.from")
                .isEqualTo(at(14).toString());

        client.get()
                .uri("/api/v1/resources/{id}/schedule?from={from}&to={to}", room, day, day.plus(Duration.ofDays(1)))
                .headers(headers -> headers.setBearerAuth(john))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.length()")
                .isEqualTo(1)
                .jsonPath("$.entries[0].kind")
                .isEqualTo("HOLD")
                .jsonPath("$.entries[0].eventId")
                .doesNotExist()
                .jsonPath("$.entries[0].occupiedUntil")
                .isEqualTo(at(16.75).toString());
    }

    /** Hazırlık süresi dahil kesişen ikinci tutma 409; hazırlık bittikten sonraki aralık serbest. */
    @Test
    void anOverlappingHoldIsRejected() {
        UUID room = room();
        holdId(room, 14, 16, ayse);

        hold(room, 15, 17, john)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0013");
        hold(room, 16, 17, john).expectStatus().isEqualTo(409);
        holdId(room, 16.5, 17.5, john);
    }

    /** Etkinlik ile tutma aynı kısıtta: kiralanabilir, slotlu kaynakta yayınlanmış etkinlik tutmayı engeller. */
    @Test
    void aPublishedEventBlocksAHold() {
        UUID studio =
                define(roomBody(List.of(Map.of("code", "A", "rows", List.of(Map.of("label", "1", "slots", 10))))));
        Map<String, Object> event = new HashMap<>(TestEvents.body("Atölye", studio, at(10)));
        event.put("prices", List.of(Map.of("section", "A", "amount", new BigDecimal("100"), "currency", "TRY")));
        var created = client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(event)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TestEvents.Created.class)
                .getResponseBody();
        assertThat(created).isNotNull();
        String id = created.id();
        client.post()
                .uri("/api/v1/events/{id}/publish", id)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isOk();

        hold(studio, 11, 12, ayse).expectStatus().isEqualTo(409);
        holdId(studio, 12.5, 13.5, ayse);
    }

    /** Süresi geçen tutma aralığı kapatmaz: yeni tutma onu siler ve yerine yazılır. */
    @Test
    void anExpiredHoldIsReplaced() {
        UUID room = room();
        String old = holdId(room, 9, 11, ayse);
        expire(old);

        String fresh = holdId(room, 10, 12, john);

        assertThat(jdbc.queryForObject(
                        "select count(*) from resource_occupancy where hold_id = ?::uuid", Integer.class, old))
                .isZero();
        release(room, old, ayse).expectStatus().isNotFound();
        release(room, fresh, john).expectStatus().isNoContent();
    }

    /**
     * Satış onayı (ADR-0042): aralığın süresi kalkar, programda SOLD görünür; fiyat tutmanınki. İkinci onay aynı
     * gövdeyi alır. Satılan aralık bırakılamaz, kesişen tutma 409.
     */
    @Test
    void theBookingServiceSellsARange() {
        UUID room = room();
        String hold = holdId(room, 14, 16, ayse);
        UUID holder = ReservationKeycloak.subject(ayse);

        byte[] first = confirm(room, hold, holder, booking)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.price.amount")
                .isEqualTo(800.0)
                .jsonPath("$.from")
                .isEqualTo(at(14).toString())
                .jsonPath("$.soldBy")
                .isEqualTo("booking-service")
                .returnResult()
                .getResponseBody();
        String again = confirm(room, hold, holder, booking)
                .expectStatus()
                .isOk()
                .returnResult(String.class)
                .getResponseBody();

        assertThat(first).isNotNull();
        assertThat(again).isEqualTo(new String(first, StandardCharsets.UTF_8));
        assertThat(jdbc.queryForObject(
                        "select count(*) from resource_occupancy where hold_id = ?::uuid and expires_at is null",
                        Integer.class,
                        hold))
                .isOne();
        client.get()
                .uri("/api/v1/resources/{id}/schedule?from={from}&to={to}", room, day, day.plus(Duration.ofDays(1)))
                .headers(headers -> headers.setBearerAuth(john))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries[0].kind")
                .isEqualTo("SOLD");
        hold(room, 15, 17, john).expectStatus().isEqualTo(409);
        release(room, hold, ayse).expectStatus().isNotFound();
    }

    /** Kullanıcı satamaz; servis başkasının adına satamaz; süresi dolan tutma satılmaz. */
    @Test
    void onlyAServiceSellsALiveRangeHoldForItsHolder() {
        UUID room = room();
        String hold = holdId(room, 9, 10, ayse);

        confirm(room, hold, ReservationKeycloak.subject(ayse), ayse)
                .expectStatus()
                .isForbidden();
        confirm(room, hold, ReservationKeycloak.subject(john), booking)
                .expectStatus()
                .isNotFound();
        expire(hold);
        confirm(room, hold, ReservationKeycloak.subject(ayse), booking)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0012");
    }

    /** Teklif (ADR-0046): fiyat tutmanınki; başkasının adına, süresi dolmuş ve satılmış tutma "yok". */
    @Test
    void theBookingServiceQuotesARange() {
        UUID room = room();
        String hold = holdId(room, 14, 16, ayse);
        String other = holdId(room, 18, 19, ayse);
        UUID holder = ReservationKeycloak.subject(ayse);

        quote(room, hold, holder, booking)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.price.amount")
                .isEqualTo(800.0)
                .jsonPath("$.holderId")
                .isEqualTo(holder.toString());
        quote(room, hold, holder, ayse).expectStatus().isForbidden();
        quote(room, hold, ReservationKeycloak.subject(john), booking)
                .expectStatus()
                .isNotFound();
        expire(other);
        quote(room, other, holder, booking).expectStatus().isNotFound();

        confirm(room, hold, holder, booking).expectStatus().isOk();
        quote(room, hold, holder, booking)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0012");
    }

    private RestTestClient.ResponseSpec quote(UUID resource, String holdId, UUID holder, String token) {
        return client.get()
                .uri("/api/v1/resources/{id}/holds/{hold}?holderId={holder}", resource, holdId, holder)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private RestTestClient.ResponseSpec confirm(UUID resource, String holdId, UUID holder, String token) {
        return client.post()
                .uri("/api/v1/resources/{id}/holds/{hold}/confirm", resource, holdId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("holderId", holder))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    /** Tutan ya da yönetici bırakır; başkası için tutma "yok". Bırakılan aralık hemen tutulabilir. */
    @Test
    void theHolderOrAnAdministratorReleases() {
        UUID room = room();
        String mine = holdId(room, 9, 10, ayse);
        String other = holdId(room, 11, 12, ayse);

        release(room, mine, john)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0012");
        release(room, mine, ayse).expectStatus().isNoContent();
        release(room, other, ada).expectStatus().isNoContent();
        release(room, mine, ayse).expectStatus().isNotFound();

        holdId(room, 9, 10, john);
    }

    /** Slotsuz kaynakta etkinlik açılmaz; kiralama koşulu olmayan kaynak tutulmaz; kural dışı aralık 400. */
    @Test
    void theResourceKindDecidesWhatIsAllowed() {
        UUID room = room();
        client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(TestEvents.body("Toplantı", room, at(10)))
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0015");

        hold(TestEvents.resource(client, orhan), 10, 11, ayse)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0014");
        hold(room, 10.25, 11.25, ayse).expectBody().jsonPath("$.errorCode").isEqualTo("INV-VAL-0029");
        hold(room, 10, 10.5, ayse).expectBody().jsonPath("$.errorCode").isEqualTo("INV-VAL-0030");
        hold(room, 11, 10, ayse).expectBody().jsonPath("$.errorCode").isEqualTo("INV-VAL-0024");
        hold(UUID.randomUUID(), 10, 11, ayse).expectStatus().isNotFound();
    }

    /** Kiralama koşulu geçersiz kaynak tanımlanmaz (400). */
    @Test
    void invalidRentalTermsAreRejected() {
        Map<String, Object> invalid = new HashMap<>(roomBody(List.of()));
        invalid.put(
                "rental",
                Map.of(
                        "hourlyPrice", Map.of("amount", new BigDecimal("400"), "currency", "TRY"),
                        "incrementMinutes", 7,
                        "minMinutes", 7,
                        "maxMinutes", 14));
        client.post()
                .uri("/api/v1/resources")
                .contentType(MediaType.APPLICATION_JSON)
                .body(invalid)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-VAL-0027");
    }

    /**
     * Aynı aralığa aynı anda 20 istek: tam bir kazanan, diğerleri 409. "Önce boş mu diye bak, sonra yaz" olsaydı
     * birkaçı birden kazanırdı.
     */
    @Test
    void concurrentHoldsOnTheSameRangeHaveOneWinner() throws Exception {
        UUID room = room();
        List<Integer> statuses = race(20, index -> hold(room, 14, 16, index % 2 == 0 ? ayse : john));

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(19);
    }

    /**
     * Kesişen birkaç süresi geçmiş tutma ve onlarla kesişen, farklı aralıklı eşzamanlı istekler: silme satırları aynı
     * sırayla kilitler, kilitlenme (40P01, 500) olmaz. Her istek ya kazanır ya 409 alır.
     */
    @Test
    void purgingExpiredHoldsConcurrentlyDoesNotDeadlock() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID room = room();
            // 08:00-09:00, 09:30-10:30, ... 14:00-15:00: hazırlık süresiyle (15 dakika) bile kesişmezler.
            for (double hour = 8; hour < 15; hour += 1.5) {
                expire(holdId(room, hour, hour + 1, ayse));
            }
            List<Integer> statuses = race(20, index -> {
                double from = 8 + index % 4 * 0.5;
                double to = 16 - index % 3 * 0.5;
                return hold(room, from, to, john);
            });

            assertThat(statuses).allMatch(status -> status == 201 || status == 409);
            assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        }
    }

    /** Zamanlanmış iş süresi geçen tutmaları siler (bu testte 200 ms aralıkla); süresi geçmeyene dokunmaz. */
    @Test
    void theScheduledJobPurgesExpiredHolds() throws InterruptedException {
        UUID room = room();
        String expired = holdId(room, 9, 10, ayse);
        String live = holdId(room, 11, 12, ayse);
        expire(expired);

        long deadline = System.nanoTime() + WAIT.toNanos();
        while (count(expired) > 0 && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }

        assertThat(count(expired)).isZero();
        assertThat(count(live)).isOne();
    }

    private int count(String hold) {
        Integer count = jdbc.queryForObject(
                "select count(*) from resource_occupancy where hold_id = ?::uuid", Integer.class, hold);
        return count == null ? 0 : count;
    }

    private interface Request {
        RestTestClient.ResponseSpec send(int index);
    }

    /** {@code count} isteği aynı anda başlatır (kapı), durum kodlarını döner. */
    private List<Integer> race(int count, Request request) throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Integer>> responses = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = i;
            responses.add(requests.submit(() -> {
                gate.await();
                return request.send(index)
                        .returnResult(String.class)
                        .getStatus()
                        .value();
            }));
        }
        gate.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> response : responses) {
            statuses.add(response.get(WAIT.toSeconds(), TimeUnit.SECONDS));
        }
        return statuses;
    }
}
