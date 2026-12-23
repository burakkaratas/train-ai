package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.clickhouse.ClickHouseReads;
import com.reservation.platform.redis.RedisNamespace;
import com.reservation.platform.test.ReservationClickHouse;
import com.reservation.platform.test.ReservationKeycloak;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.util.UriBuilder;

/**
 * Raporların önbelleği ve ClickHouse'un yokluğu (ADR-0085). Önbellek Redis'te, anahtarda kapsam; isabette ClickHouse'a
 * gidilmez (sunucu dondurulur, rapor yine gelir). Donmuş ClickHouse'ta yeni rapor sorgu süresi sonra 502, beşinci
 * düşüşten sonra devre açık: 503 ve {@code Retry-After}, beklemeden. Sorgu süresi testte 1 s.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"spring.kafka.listener.auto-startup=false", "reservation.clickhouse.reader.query-timeout=1s"})
@AutoConfigureRestTestClient
class ReportCacheIT {

    static final LocalDate DAY = LocalDate.parse("2026-12-24");
    static final Instant NOON = Instant.parse("2026-12-24T12:00:00Z");

    record Revenue(List<RevenueDay> days) {}

    record RevenueDay(LocalDate day, String currency, double net) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    RedisNamespace namespace;

    @Autowired
    ClickHouseReads reads;

    final String ada = ReservationKeycloak.accessToken("ada");
    final String orhan = ReservationKeycloak.accessToken("orhan");
    final UUID orhanId = ReservationKeycloak.subject(orhan);
    final UUID provider = UUID.randomUUID();
    final UUID resource = UUID.randomUUID();
    boolean paused;

    @LocalServerPort
    int port;

    @AfterEach
    void clickHouseIsBack() {
        if (paused) {
            ReservationClickHouse.unpause();
        }
        reads.circuit().reset();
    }

    /** Sunucuyu dondurur; test bitince sürdürülür. */
    private void pause() {
        ReservationClickHouse.pause();
        paused = true;
    }

    /**
     * İkinci istek önbellekten: ClickHouse donmuşken aynı rapor hemen gelir. Anahtar okunur biçimde, süresi 30 s'yi
     * aşmaz; değer raporun JSON'u.
     */
    @Test
    void aHitDoesNotGoToClickHouse() throws SQLException {
        payment(provider, "480.00");
        refresh();
        Function<UriBuilder, URI> revenue =
                uri -> revenue(uri, DAY).queryParam("providerId", provider).build();

        assertThat(get(ada, revenue).days()).containsExactly(new RevenueDay(DAY, "TRY", 480.00));
        String key =
                namespace.key("report", "revenue", "provider=" + provider, "from=" + DAY + "&to=" + DAY.plusDays(1));
        assertThat(redis.getExpire(key)).isBetween(1L, 30L);

        pause();
        Instant started = Instant.now();
        assertThat(get(ada, revenue).days()).containsExactly(new RevenueDay(DAY, "TRY", 480.00));
        assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofMillis(900));
    }

    /**
     * Başka kapsamın önbelleği okunmaz: aynı gün, aynı parametreler; sağlayıcı kendi gelirini, yönetici seçtiği
     * sağlayıcınınkini, sağlayıcı seçmeyen yönetici hepsini görür. Üçü ayrı anahtar.
     */
    @Test
    void anotherScopeNeverReadsTheCache() throws SQLException {
        LocalDate day = DAY.plusDays(10);
        payment(orhanId, "100.00", day);
        payment(provider, "7.00", day);
        refresh();

        assertThat(get(orhan, uri -> revenue(uri, day).build()).days())
                .containsExactly(new RevenueDay(day, "TRY", net(orhanId, day)));
        assertThat(get(
                                ada,
                                uri -> revenue(uri, day)
                                        .queryParam("providerId", provider)
                                        .build())
                        .days())
                .containsExactly(new RevenueDay(day, "TRY", 7.00));
        assertThat(get(ada, uri -> revenue(uri, day).build()).days())
                .singleElement()
                .satisfies(all -> assertThat(all.net()).isGreaterThanOrEqualTo(107.00));
        assertThat(redis.hasKey(namespace.key("report", "revenue", "provider=" + orhanId, query(day))))
                .isTrue();
        assertThat(redis.hasKey(namespace.key("report", "revenue", "provider=" + provider, query(day))))
                .isTrue();
        assertThat(redis.hasKey(namespace.key("report", "revenue", "all", query(day))))
                .isTrue();
    }

    /** Her rapor önbellekten okunduğunda ilk yanıtın aynısı: JSON'a yazılır, aynı türe okunur. */
    @Test
    void everyReportComesBackFromTheCacheAsItWent() throws SQLException {
        payment(provider, "480.00");
        refresh();
        List<Function<UriBuilder, URI>> reports = List.of(
                uri -> revenue(uri, DAY).queryParam("providerId", provider).build(),
                uri -> uri.path("/api/v1/reports/funnel")
                        .queryParam("from", DAY)
                        .queryParam("to", DAY.plusDays(1))
                        .queryParam("providerId", provider)
                        .build(),
                uri -> uri.path("/api/v1/reports/occupancy/resources/{id}")
                        .queryParam("from", NOON.minusSeconds(3600))
                        .queryParam("to", NOON)
                        .queryParam("providerId", provider)
                        .build(resource),
                uri -> uri.path("/api/v1/reports/bookings")
                        .queryParam("from", NOON.minusSeconds(3600))
                        .queryParam("to", NOON)
                        .queryParam("providerId", provider)
                        .build());
        for (Function<UriBuilder, URI> report : reports) {
            String first = raw(report);
            assertThat(raw(report)).isEqualTo(first);
        }
        assertThat(redis.hasKey(namespace.key("report", "funnel", "provider=" + provider, query(DAY))))
                .isTrue();
    }

    /**
     * Donmuş ClickHouse: önbellekte olmayan rapor sorgu süresi (1 s) sonra 502 {@code PLT-API-0001}; beş düşüşten
     * sonra devre açık, rapor denenmeden 503 {@code PLT-API-0004} ve {@code Retry-After}. İstek sınırsız beklemez.
     */
    @Test
    void aFrozenClickHouseOpensTheCircuit() throws Exception {
        pause();
        for (int call = 0; call < 5; call++) {
            LocalDate day = DAY.plusDays(100 + call);
            expectError(
                    uri -> revenue(uri, day).queryParam("providerId", provider).build(), 502, "PLT-API-0001");
        }
        assertThat(reads.circuit().state()).isEqualTo("open");

        // Ham istemci: testin RestTestClient'ı platformun yeniden denemesini taşır (ADR-0069), 503'ü Retry-After kadar
        // bekleyip yeniden dener; burada servisin ilk yanıtı ölçülür.
        Instant started = Instant.now();
        HttpResponse<String> open = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/reports/revenue?from="
                                        + DAY.plusDays(200) + "&to=" + DAY.plusDays(201) + "&providerId=" + provider))
                                .header("Authorization", "Bearer " + ada)
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofMillis(900));
        assertThat(open.statusCode()).isEqualTo(503);
        assertThat(open.headers().firstValue("Retry-After")).hasValue("10");
        assertThat(open.body()).contains("\"errorCode\":\"PLT-API-0004\"");
    }

    private static UriBuilder revenue(UriBuilder uri, LocalDate day) {
        return uri.path("/api/v1/reports/revenue").queryParam("from", day).queryParam("to", day.plusDays(1));
    }

    private static String query(LocalDate day) {
        return "from=" + day + "&to=" + day.plusDays(1);
    }

    private Revenue get(String token, Function<UriBuilder, URI> uri) {
        return Objects.requireNonNull(client.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Revenue.class)
                .returnResult()
                .getResponseBody());
    }

    private String raw(Function<UriBuilder, URI> uri) {
        return Objects.requireNonNull(client.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void expectError(Function<UriBuilder, URI> uri, int status, String code) {
        client.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    /** Sağlayıcının o günkü bütün tahsilatları: başka testler aynı sağlayıcıya (orhan) yazmış olabilir. */
    private static double net(UUID provider, LocalDate day) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.OWNER);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT toFloat64(sum(signed_amount)) FROM fact_payment FINAL"
                        + " WHERE provider_id = toUUID('" + provider + "') AND toDate(occurred_at) = '" + day
                        + "' AND outcome IN ('CAPTURED', 'REFUNDED')")) {
            result.next();
            return result.getDouble(1);
        }
    }

    private static void payment(UUID provider, String amount) throws SQLException {
        payment(provider, amount, DAY);
    }

    private static void payment(UUID provider, String amount, LocalDate day) throws SQLException {
        Instant at = day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600);
        execute(
                ReservationClickHouse.OWNER,
                "INSERT INTO fact_payment VALUES (toUUID('" + provider + "'), fromUnixTimestamp64Milli("
                        + at.toEpochMilli() + ", 'UTC'), toUUID('" + UUID.randomUUID() + "'), 1, toUUID('"
                        + UUID.randomUUID() + "'), 'CAPTURED', " + amount + ", " + amount + ", 'TRY', NULL, toUUID('"
                        + UUID.randomUUID() + "'))");
    }

    private static void refresh() throws SQLException {
        String view = ReservationClickHouse.DATABASE + ".revenue_daily_refresh";
        execute(ReservationClickHouse.ADMIN, "SYSTEM REFRESH VIEW " + view);
        execute(ReservationClickHouse.ADMIN, "SYSTEM WAIT VIEW " + view);
    }

    private static void execute(String user, String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(user);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
