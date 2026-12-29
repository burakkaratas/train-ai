package com.reservation.membership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Plan kataloğu, uçtan uca (ADR-0103): gerçek sunucu, Keycloak, PostgreSQL. orhan ve zeynep iki ayrı sağlayıcı. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class PlanApiIT {

    record Version(
            int number,
            BigDecimal amount,
            String currency,
            int discountPercent,
            @Nullable Integer maxOpenHolds) {}

    record Plan(
            UUID id,
            UUID providerId,
            String name,
            Version current,
            @Nullable String closedAt) {}

    record PlanPage(List<Plan> items, @Nullable UUID next) {}

    record VersionPage(List<Version> items, @Nullable Integer next) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Test
    void aProviderOpensAPlanAndACustomerReadsIt() {
        var created = send(HttpMethod.POST, "/api/v1/plans", "orhan", null, """
                        {"name": "Altın", "terms": {"amount": 149.9, "currency": "TRY", "periodMonths": 1,
                         "discountPercent": 10, "earlyAccessHours": 24, "maxOpenHolds": 5}}""")
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(HttpHeaders.ETAG, "\"0\"")
                .expectBody(Plan.class)
                .returnResult();
        Plan plan = Objects.requireNonNull(created.getResponseBody());

        assertThat(Objects.requireNonNull(created.getResponseHeaders().getLocation())
                        .getPath())
                .isEqualTo("/api/v1/plans/" + plan.id());
        assertThat(plan.current()).isEqualTo(new Version(1, new BigDecimal("149.90"), "TRY", 10, 5));
        assertThat(read(plan.id())).isEqualTo(plan);
        assertThat(audit(plan.id())).containsExactly("orhan plan.open success");
    }

    /** Kabul ölçütü: yeni sürümden sonra eski sürüm olduğu gibi okunur; verilmeyen avantaj taşınmaz. */
    @Test
    void aNewVersionLeavesTheOldOneAsItWas() {
        Plan plan = open("orhan", "Gümüş", 100);

        send(HttpMethod.POST, "/api/v1/plans/" + plan.id() + "/versions", "orhan", "\"0\"", terms(200))
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.ETAG, "\"1\"");

        assertThat(read(plan.id()).current()).isEqualTo(new Version(2, new BigDecimal("200.00"), "TRY", 0, null));
        VersionPage first = versions(plan.id(), "?limit=1");
        assertThat(first.items()).extracting(Version::number).containsExactly(2);
        assertThat(first.next()).isEqualTo(2);
        VersionPage last = versions(plan.id(), "?limit=1&after=2");
        assertThat(last.items()).containsExactly(plan.current());
        assertThat(last.next()).isNull();
        // Denetim kaydı ücretin neyken ne olduğunu söyler (ADR-0088).
        assertThat(jdbc.sql("""
                        select concat_ws('>', before_state ->> 'price', after_state ->> 'price')
                          from audit_event where target_id = :id and action = 'plan.publish'""")
                        .param("id", plan.id().toString())
                        .query(String.class)
                        .single())
                .isEqualTo("100.00>200.00");
    }

    /** Yayınlanan sürüm veritabanında da değişmez: uygulamanın rolünün buna yetkisi yok (V1). */
    @Test
    void theDatabaseRefusesToRewriteAPublishedVersion() {
        Plan plan = open("orhan", "Değişmez", 100);

        for (String sql : List.of(
                "update plan_version set price_amount = 1 where plan_id = :id",
                "delete from plan_version where plan_id = :id")) {
            assertThatThrownBy(() -> jdbc.sql(sql).param("id", plan.id()).update())
                    .hasMessageContaining("permission denied for table plan_version");
        }
        assertThat(read(plan.id())).isEqualTo(plan);
    }

    /** Kabul ölçütü: başkasının planı 404, müşteri 403; deneme denetim kaydında, plan aynı. */
    @Test
    void aProviderCannotChangeAnothersPlan() {
        Plan plan = open("orhan", "Orhan'ın", 100);
        String path = "/api/v1/plans/" + plan.id();

        problem(send(HttpMethod.POST, path + "/versions", "zeynep", null, terms(1)), 404, "MBR-BUS-0001");
        problem(send(HttpMethod.POST, path + "/close", "zeynep", null, null), 404, "MBR-BUS-0001");
        send(HttpMethod.POST, path + "/close", "ayse", null, null)
                .expectStatus()
                .isForbidden();

        assertThat(read(plan.id())).isEqualTo(plan);
        assertThat(audit(plan.id()))
                .containsExactly(
                        "orhan plan.open success",
                        "zeynep plan.publish failure MBR-BUS-0001",
                        "zeynep plan.close failure MBR-BUS-0001");
        // Yönetici muaf (ADR-0014).
        send(HttpMethod.POST, path + "/close", "ada", null, null).expectStatus().isOk();
    }

    @Test
    void aClosedPlanLeavesTheListAndDoesNotChange() {
        Plan plan = open("zeynep", "Kapanan", 100);
        String path = "/api/v1/plans/" + plan.id();
        assertThat(ids(list("?limit=100&providerId=" + plan.providerId(), "ayse")))
                .contains(plan.id());

        send(HttpMethod.POST, path + "/close", "zeynep", "\"0\"", null)
                .expectStatus()
                .isOk();

        assertThat(read(plan.id()).closedAt()).isNotNull();
        assertThat(ids(list("?limit=100&providerId=" + plan.providerId(), "ayse")))
                .doesNotContain(plan.id());
        assertThat(ids(list("?limit=100&mine=true", "zeynep"))).contains(plan.id());
        problem(send(HttpMethod.POST, path + "/close", "zeynep", null, null), 409, "MBR-BUS-0002");
        problem(send(HttpMethod.POST, path + "/versions", "zeynep", null, terms(5)), 409, "MBR-BUS-0002");
    }

    /** Kendi listesi yeniden eskiye ve sayfa sayfa; başkasının planı ve providerId etkisiz. */
    @Test
    void theOwnListIsNewestFirst() {
        Plan older = open("zeynep", "Eski", 100);
        Plan newer = open("zeynep", "Yeni", 100);
        Plan others = open("orhan", "Başkasının", 100);

        PlanPage page = list("?limit=1&mine=true&providerId=" + others.providerId(), "zeynep");
        assertThat(ids(page)).containsExactly(newer.id());
        assertThat(ids(list("?limit=1&mine=true&after=" + page.next(), "zeynep")))
                .containsExactly(older.id());
    }

    /** Bütün sağlayıcıların açık planları, eskiden yeniye; imleç kaldığı yerden sürer. */
    @Test
    void theOpenPlansOfEveryProviderArePagedInOrder() {
        Plan first = open("orhan", "Bir", 100);
        Plan second = open("zeynep", "İki", 100);

        PlanPage page = list("?limit=1&after=" + first.id(), "ayse");
        assertThat(ids(page)).containsExactly(second.id());
        assertThat(ids(list("?limit=5&after=" + first.id() + "&providerId=" + first.providerId(), "ayse")))
                .doesNotContain(second.id());
        assertThat(list("?limit=1", "ayse").items()).hasSize(1);
    }

    @Test
    void invalidRequestsAreRejectedWithTheirCode() {
        Plan plan = open("orhan", "Aynı", 100);
        String versions = "/api/v1/plans/" + plan.id() + "/versions";

        problem(send(HttpMethod.POST, versions, "orhan", null, terms(100)), 409, "MBR-BUS-0003");
        problem(send(HttpMethod.POST, versions, "orhan", "\"9\"", terms(200)), 412, "PLT-BUS-0002");
        problem(send(HttpMethod.POST, versions, "orhan", null, terms(0)), 400, "MBR-VAL-0001");
        problem(send(HttpMethod.POST, versions, "orhan", null, "{}"), 400, "PLT-VAL-0001");
        problem(
                send(HttpMethod.GET, "/api/v1/plans/" + UUID.randomUUID() + "/versions", "ayse", null, null),
                404,
                "MBR-BUS-0001");
    }

    /**
     * Aynı plana iki yayın: kilidi bekleyen istek, beklerken yazılan sürümü görür ve sonraki numarayı alır. Kilit ve okuma
     * tek sorguda olsaydı eski sürümü görür, aynı numarayı yazmaya çalışırdı. Sıra şansa bırakılmaz: ilk yayının yerine
     * test kilidi tutar, ikinci istek gerçekten beklemeye başlayınca sürümü yazar ve bırakır.
     */
    @Test
    void aPublishWaitingForTheLockSeesTheVersionWrittenMeanwhile() throws Exception {
        Plan plan = open("orhan", "Yarış", 100);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> waiting = transactions.execute(_ -> {
                jdbc.sql("update plan set revision = revision + 1 where id = :id")
                        .param("id", plan.id())
                        .update();
                Future<?> publish = executor.submit(() -> send(
                                HttpMethod.POST, "/api/v1/plans/" + plan.id() + "/versions", "orhan", null, terms(300))
                        .expectStatus()
                        .isOk());
                awaitLockWaiter();
                jdbc.sql("""
                                insert into plan_version (plan_id, number, price_amount, price_currency, period_months,
                                                          discount_percent, early_access_hours, published_at)
                                values (:id, 2, 200, 'TRY', 1, 0, 0, now())""").param("id", plan.id()).update();
                return publish;
            });
            Objects.requireNonNull(waiting).get(30, TimeUnit.SECONDS);
        }

        assertThat(versions(plan.id(), "").items())
                .extracting(Version::number, version -> version.amount().intValue())
                .containsExactly(tuple(3, 300), tuple(2, 200), tuple(1, 100));
    }

    /** Başka bir bağlantı, bu işlemin (testin) tuttuğu kilidi beklemeye başlayana dek; en çok 20 saniye. */
    private void awaitLockWaiter() {
        for (int i = 0; i < 200; i++) {
            boolean blocked = jdbc.sql("""
                            select exists (select 1 from pg_stat_activity
                                            where pg_backend_pid() = any (pg_blocking_pids(pid)))""").query(Boolean.class).single();
            if (blocked) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        }
        throw new AssertionError("hiçbir istek kilidi beklemiyor");
    }

    private Plan open(String username, String name, int amount) {
        return Objects.requireNonNull(send(
                        HttpMethod.POST,
                        "/api/v1/plans",
                        username,
                        null,
                        "{\"name\": \"" + name + "\", \"terms\": " + terms(amount) + "}")
                .expectStatus()
                .isCreated()
                .expectBody(Plan.class)
                .returnResult()
                .getResponseBody());
    }

    private static String terms(int amount) {
        return "{\"amount\": " + amount + ", \"currency\": \"TRY\", \"periodMonths\": 1}";
    }

    private Plan read(UUID id) {
        return get("/api/v1/plans/" + id, "ayse", Plan.class);
    }

    private VersionPage versions(UUID id, String query) {
        return get("/api/v1/plans/" + id + "/versions" + query, "ayse", VersionPage.class);
    }

    private PlanPage list(String query, String username) {
        return get("/api/v1/plans" + query, username, PlanPage.class);
    }

    private static List<UUID> ids(PlanPage page) {
        return page.items().stream().map(Plan::id).toList();
    }

    private <T> T get(String uri, String username, Class<T> type) {
        return Objects.requireNonNull(send(HttpMethod.GET, uri, username, null, null)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private RestTestClient.ResponseSpec send(
            HttpMethod method, String uri, String username, @Nullable String ifMatch, @Nullable String body) {
        var request = client.method(method).uri(uri).headers(headers -> {
            headers.setBearerAuth(ReservationKeycloak.accessToken(username));
            if (ifMatch != null) {
                headers.setIfMatch(ifMatch);
            }
        });
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON).body(body).exchange();
    }

    private static void problem(RestTestClient.ResponseSpec response, int status, String code) {
        response.expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    private List<String> audit(UUID target) {
        return jdbc.sql("""
                        select concat_ws(' ', actor_name, action, outcome, error_code)
                          from audit_event where target_type = 'plan' and target_id = :id order by id""")
                .param("id", target.toString())
                .query((rs, _) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }
}
