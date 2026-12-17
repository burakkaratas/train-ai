package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.application.port.in.ResourceCommands;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SectionPrice;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Aynı etkinliği aynı anda değiştiren istekler, gerçek PostgreSQL'de (ADR-0028).
 *
 * <p>Sıra rastlantıya bırakılmaz. Test, ayrı bir bağlantıda satırı kendisi kilitler ({@code select ... for update}),
 * komutları başlatır ve her birinin kilit beklediğini PostgreSQL'den görür ({@code pg_stat_activity}). Sonra kilidi
 * bırakır. PostgreSQL bekleyenleri geliş sırasıyla geçirir.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventConcurrencyIT {

    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final Requester PROVIDER = Requester.user(UUID.fromString("55555555-5555-4555-8555-555555555555"));

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    EventCommands commands;

    @Autowired
    ResourceCommands resources;

    @Autowired
    EventQueries queries;

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RestTestClient client;

    private final String orhan = ReservationKeycloak.accessToken("orhan");
    private final ExecutorService requests = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopRequests() {
        requests.shutdownNow();
    }

    /**
     * Kayıp güncelleme olmaz. Erteleme ve iptal aynı anda gelir. İptal ertelemenin bitmesini bekler, sonra güncel hâli
     * okur: ertelenmiş tarih iptalden sonra da durur. Kilit olmasaydı iki komut da eski hâli okurdu. İptalin
     * {@code UPDATE}'i ertelemenin yazdığı tarihi eski tarihle ezerdi ya da sürüm tutmadığı için reddedilirdi.
     */
    @Test
    void concurrentCommandsDoNotLoseUpdates() throws Exception {
        Resource resource = resources.define(
                new DefineResourceCommand(
                        "Kaynak",
                        List.of(new Section(new SectionCode("A"), List.of(new SeatRow("1", 10)))),
                        Duration.ZERO,
                        null),
                PROVIDER);
        Event event = commands.create(
                new CreateEventCommand(
                        "Kilit",
                        resource.id(),
                        Instant.now().plus(Duration.ofDays(10)).truncatedTo(ChronoUnit.SECONDS),
                        Instant.now()
                                .plus(Duration.ofDays(10))
                                .plus(Duration.ofHours(2))
                                .truncatedTo(ChronoUnit.SECONDS),
                        List.of(new SectionPrice(new SectionCode("A"), Money.of(BigDecimal.TEN, "TRY")))),
                PROVIDER);
        Instant later = event.startsAt().plus(Duration.ofDays(1));
        Future<Event> rescheduled;
        Future<Event> cancelled;

        try (Connection holder = lockRow(event.id())) {
            rescheduled =
                    requests.submit(() -> commands.reschedule(event.id(), later, ExpectedVersion.any(), PROVIDER));
            awaitLockWaiters(1);
            cancelled = requests.submit(() -> commands.cancel(event.id(), ExpectedVersion.any(), PROVIDER));
            awaitLockWaiters(2);
            holder.commit();
        }

        assertThat(rescheduled.get(WAIT.toSeconds(), TimeUnit.SECONDS).version())
                .isEqualTo(1);
        assertThat(cancelled.get(WAIT.toSeconds(), TimeUnit.SECONDS).version()).isEqualTo(2);
        assertThat(queries.get(event.id(), PROVIDER))
                .extracting(Event::startsAt, Event::status, Event::version)
                .containsExactly(later, EventStatus.CANCELLED, 2L);
    }

    /** Kilit 5 saniyede alınamazsa istek beklemeyi bırakır: 409, {@code PLT-BUS-0003}. Satır değişmez. */
    @Test
    void lockWaitEndsWithConflict() throws Exception {
        String id = create();

        try (Connection holder = lockRow(new EventId(UUID.fromString(id)))) {
            long started = System.nanoTime();
            // Ayrı thread'de: zaman aşımı çalışmasaydı istek sonsuza kadar beklerdi, test de asılı kalırdı.
            Future<EntityExchangeResult<String>> response = requests.submit(() -> client.post()
                    .uri("/api/v1/events/{id}/cancel", id)
                    .headers(headers -> headers.setBearerAuth(orhan))
                    .exchange()
                    .expectBody(String.class)
                    .returnResult());
            EntityExchangeResult<String> result = response.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            Duration waited = Duration.ofNanos(System.nanoTime() - started);

            assertThat(result.getStatus().value()).isEqualTo(409);
            assertThat(result.getResponseBody()).contains("\"errorCode\":\"PLT-BUS-0003\"");
            assertThat(waited).isBetween(Duration.ofMillis(4500), WAIT);
            holder.rollback();
        }

        assertThat(jdbc.queryForObject("select status from event where id = ?::uuid", String.class, id))
                .isEqualTo("DRAFT");
    }

    /**
     * Eski bir okumaya dayanan komut (ADR-0028). Yanıtlar sürümü {@code ETag} olarak taşır. Eski sürümle gelen komut
     * 412 alır; güncel sürümle ya da {@code If-Match}'siz gelen komut uygulanır.
     */
    @Test
    void ifMatchRejectsAStaleRead() {
        String id = create();
        client.get()
                .uri("/api/v1/events/{id}", id)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectHeader()
                .valueEquals(HttpHeaders.ETAG, "\"0\"");

        command(id, "publish", "\"0\"").expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.ETAG, "\"1\"");

        // Sağlayıcı sayfayı sürüm 0'dayken açmıştı; bu arada etkinlik yayınlandı.
        command(id, "cancel", "\"0\"")
                .expectStatus()
                .isEqualTo(412)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0002")
                .jsonPath("$.detail")
                .isEqualTo("Kaynak siz okuduktan sonra değişti (If-Match: \"0\", güncel sürüm: \"1\")."
                        + " Güncel hâlini alıp yeniden deneyin.");
        assertThat(jdbc.queryForObject("select status from event where id = ?::uuid", String.class, id))
                .isEqualTo("PUBLISHED");

        command(id, "cancel", "\"1\"").expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.ETAG, "\"2\"");
    }

    private RestTestClient.ResponseSpec command(String id, String command, String ifMatch) {
        return client.post()
                .uri("/api/v1/events/{id}/{command}", id, command)
                .headers(headers -> {
                    headers.setBearerAuth(orhan);
                    headers.set(HttpHeaders.IF_MATCH, ifMatch);
                })
                .exchange();
    }

    /** Uygulamanın havuzundan ayrı bir bağlantı ve işlem; satırı işlem bitene kadar kilitler. */
    private Connection lockRow(EventId id) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement lock = connection.prepareStatement("select id from event where id = ? for update")) {
            lock.setObject(1, id.value());
            lock.executeQuery().close();
        }
        return connection;
    }

    /** PostgreSQL'e sorar: kaç bağlantı bir kilidi bekliyor? Uygulamanın rolü kendi bağlantılarını görebilir. */
    private void awaitLockWaiters(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock'"
                            + " and datname = current_database()",
                    Integer.class);
            if (waiting != null && waiting >= expected) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError(expected + " lock waiter(s) expected within " + WAIT);
    }

    private String create() {
        var body = client.post()
                .uri("/api/v1/events")
                .contentType(MediaType.APPLICATION_JSON)
                .body(TestEvents.body(
                        "Kilit",
                        TestEvents.resource(client, orhan),
                        Instant.now().plus(Duration.ofDays(5)).truncatedTo(ChronoUnit.SECONDS)))
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(HttpHeaders.ETAG, "\"0\"")
                .returnResult(EventApiIT.CreatedEvent.class)
                .getResponseBody();
        assertThat(body).isNotNull();
        return body.id();
    }
}
