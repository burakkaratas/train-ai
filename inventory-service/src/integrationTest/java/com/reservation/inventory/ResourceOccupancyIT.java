package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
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
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Kaynakta kesişen aralık yok (ADR-0036), gerçek PostgreSQL'de, HTTP üzerinden.
 *
 * <p>Kuralı dışlama kısıtı ({@code EXCLUDE USING gist}) korur. Aynı anda gelen iki yayınlamanın sırası rastlantıya
 * bırakılmaz: test, ayrı bir bağlantıda aralığı kendisi kaplar ve işlemi açık bırakır (birinci yayınlama). Uygulamanın
 * yayınlaması kısıtın kararını bekler; test bunu PostgreSQL'den görür, sonra işlemini onaylar ya da geri alır.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ResourceOccupancyIT {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    private final String orhan = ReservationKeycloak.accessToken("orhan");
    private final String ayse = ReservationKeycloak.accessToken("ayse");
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    private final Instant start = Instant.now().plus(Duration.ofDays(5)).truncatedTo(ChronoUnit.HOURS);

    @AfterEach
    void stopRequests() {
        requests.shutdownNow();
    }

    /** Aynı saatte iki etkinlik: ilk yayınlanan kazanır, ikincisi 409 alır ve taslak kalır; koltuğu oluşmaz. */
    @Test
    void theSecondOverlappingEventIsRejectedAndStaysADraft() {
        UUID hall = TestEvents.resource(client, orhan);
        String first = create(hall, start);
        String second = create(hall, start.plus(Duration.ofHours(1)));
        publish(first).expectStatus().isOk();

        publish(second)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0013");

        assertThat(jdbc.queryForObject("select status from event where id = ?::uuid", String.class, second))
                .isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject(
                        "select count(*) from event_seat where event_id = ?::uuid", Integer.class, second))
                .isZero();
    }

    /** Yarım açık aralık: biri bittiği anda başlayan etkinlik yayınlanır; iptal kaynağı bırakır. */
    @Test
    void adjacentEventsFitAndCancellingFreesTheResource() {
        UUID hall = TestEvents.resource(client, orhan);
        String morning = create(hall, start);
        String noon = create(hall, start.plus(Duration.ofHours(2)));
        String replacement = create(hall, start);
        publish(morning).expectStatus().isOk();
        publish(noon).expectStatus().isOk();
        publish(replacement).expectStatus().isEqualTo(409);

        command(morning, "cancel").expectStatus().isOk();

        publish(replacement).expectStatus().isOk();
    }

    /** Program: herkes görür, yalnızca yayınlanmışlar, başlangıca göre. */
    @Test
    void theScheduleShowsPublishedEventsInOrder() {
        UUID hall = TestEvents.resource(client, orhan);
        String evening = create(hall, start.plus(Duration.ofHours(4)));
        String morning = create(hall, start);
        create(hall, start.plus(Duration.ofHours(2)));
        publish(evening).expectStatus().isOk();
        publish(morning).expectStatus().isOk();

        client.get()
                .uri("/api/v1/resources/{id}/schedule?from={from}&to={to}", hall, start, start.plus(Duration.ofDays(1)))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries[*].eventId")
                .isEqualTo(List.of(morning, evening))
                .jsonPath("$.entries[0].occupiedUntil")
                .isEqualTo(start.plus(Duration.ofHours(2)).toString());
    }

    /**
     * Aynı anda iki yayınlama, birincisi onaylanır: ikincisi kısıtın kararını bekler, sonra 409. "Önce boş mu diye
     * bak, sonra yaz" olsaydı ikisi de boş görür, ikisi de yazardı.
     */
    @Test
    void aConcurrentPublishWaitsAndLosesWhenTheFirstCommits() throws Exception {
        EntityExchangeResult<String> result = publishWhileAnotherHolds(true);

        assertThat(result.getStatus().value()).isEqualTo(409);
        assertThat(result.getResponseBody()).contains("\"errorCode\":\"INV-BUS-0013\"");
    }

    /** Birincisi geri alınırsa bekleyen yayınlama kazanır: kaynak boşalmıştır. */
    @Test
    void aConcurrentPublishWaitsAndWinsWhenTheFirstRollsBack() throws Exception {
        EntityExchangeResult<String> result = publishWhileAnotherHolds(false);

        assertThat(result.getStatus().value()).isEqualTo(200);
    }

    private EntityExchangeResult<String> publishWhileAnotherHolds(boolean commit) throws Exception {
        UUID hall = TestEvents.resource(client, orhan);
        String other = create(hall, start);
        String mine = create(hall, start.plus(Duration.ofMinutes(30)));

        try (Connection holder = occupy(hall, other, start, start.plus(Duration.ofHours(2)))) {
            Future<EntityExchangeResult<String>> response =
                    requests.submit(() -> publish(mine).expectBody(String.class).returnResult());
            awaitLockWaiter();
            if (commit) {
                holder.commit();
            } else {
                holder.rollback();
            }
            return response.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }
    }

    /** Uygulamanın havuzundan ayrı bir bağlantı: aralığı kaplar, işlemi açık bırakır. */
    private Connection occupy(UUID resource, String event, Instant from, Instant until) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement insert = connection.prepareStatement(
                "insert into resource_occupancy (event_id, resource_id, period) values (?::uuid, ?, tstzrange(?, ?))")) {
            insert.setString(1, event);
            insert.setObject(2, resource);
            insert.setObject(3, from.atOffset(ZoneOffset.UTC));
            insert.setObject(4, until.atOffset(ZoneOffset.UTC));
            insert.executeUpdate();
        }
        return connection;
    }

    private void awaitLockWaiter() throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock'"
                            + " and datname = current_database()",
                    Integer.class);
            if (waiting != null && waiting >= 1) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("a lock waiter expected within " + WAIT);
    }

    /** {@code startsAt}'tan iki saat süren bir taslak. */
    private String create(UUID resource, Instant startsAt) {
        Map<String, Object> body = TestEvents.body("Seans", resource, startsAt);
        var created = client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(TestEvents.Created.class)
                .getResponseBody();
        assertThat(created).isNotNull();
        return created.id();
    }

    private RestTestClient.ResponseSpec publish(String id) {
        return command(id, "publish");
    }

    private RestTestClient.ResponseSpec command(String id, String command) {
        return client.post()
                .uri("/api/v1/events/{id}/{command}", id, command)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange();
    }
}
