package com.reservation.loadtest.booking;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jmesPath;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Session;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Rezervasyon akışı uçtan uca (ADR-0073): her kullanıcı gateway üzerinden bir yer tutar, rezervasyonu açar ve öder. Üç
 * isteğin her biri veritabanına yazar; ödeme koreografiyle ilerler (ADR-0074: booking.events → payment → payment.events →
 * inventory → inventory.events → booking), istemci sonucu sorgular. Ölçülen şey bağlantı havuzunun yük altındaki davranışı: havuz boyutu Helm values'la değiştirilip aynı
 * koşu tekrarlanır, gecikme yüzdelikleri ve havuzun bekleyen isteği ({@code db_client_connection_pending_requests})
 * karşılaştırılır.
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): token'lar, ayakta bölümü {@value #CAPACITY} yerlik bir kaynak, yayınlanmış bir
 *       etkinlik.
 *   <li><b>Rezervasyon yapan</b> (açık model: önce {@code loadtest.rampSeconds} s'de 1'den {@code loadtest.rate}'e,
 *       sonra {@code loadtest.seconds} s sabit): 1 yer tut (201), rezervasyonu aç (201), kartla öde (202, yeni
 *       {@code Idempotency-Key}), sonucu {@code pollMillis} arayla sorgula (CONFIRMED; ADR-0074).
 *   <li><b>Yenileyici</b> (dört dakikada bir): belirteçleri tazeler; Keycloak erişim belirteci beş dakika yaşar.
 * </ol>
 *
 * <p>Açık model bilinçli: gelen yük gecikmeye bağlı değil, sistem yavaşlayınca eşzamanlı istek artar ve havuz o zaman
 * dolar (kapalı modelde kullanıcı bekler, yük kendiliğinden düşer).
 *
 * <p>Ayarlar ({@code -Ploadtest.xxx=...}): {@code baseUrl} (gateway, varsayılan {@value #DEFAULT_BASE_URL}),
 * {@code tokenUrl}, {@code rate} (kullanıcı/s, varsayılan 10), {@code rampSeconds} (varsayılan 30), {@code seconds}
 * (varsayılan 120), {@code maxFailed} (varsayılan 0), {@code p95Millis} (her adım, varsayılan 2000), {@code pollMillis}
 * (sonucu sorgulama aralığı, varsayılan {@value #POLL_EVERY_MILLIS}; küçük aralık uçtan uca süreyi inceltir).
 */
public final class BookingFlowSimulation extends Simulation {

    static final String DEFAULT_BASE_URL = "http://localhost:8080";
    static final String DEFAULT_TOKEN_URL = "http://localhost:8180/realms/reservation/protocol/openid-connect/token";

    static final String HOLD = "1 yer tut";
    static final String BOOK = "rezervasyon";
    static final String PAY = "ödeme";
    static final String POLL = "sonucu sorgula";
    static final String SETTLED = "öde ve onay";
    /** Sonucu bekleyen sorgunun varsayılan aralığı (ADR-0074). */
    static final long POLL_EVERY_MILLIS = 200;

    /** Sonuç en çok bu kadar beklenir; sorgu sayısı aralıktan hesaplanır. */
    static final Duration SETTLE_TIMEOUT = Duration.ofSeconds(30);

    /** Bölümün yeri; en çok {@code Section.MAX_STANDING} (50 000). Varsayılan koşu ~1 500 rezervasyon. */
    static final int CAPACITY = 50_000;

    /** Belirteç yenileme aralığı (s); Keycloak realm'inde erişim belirteci 300 s. */
    static final int TOKEN_REFRESH_SECONDS = 240;

    private final String baseUrl = System.getProperty("loadtest.baseUrl", DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", DEFAULT_TOKEN_URL);
    private final int rate = Integer.getInteger("loadtest.rate", 10);
    private final int rampSeconds = Integer.getInteger("loadtest.rampSeconds", 30);
    private final int seconds = Integer.getInteger("loadtest.seconds", 120);
    private final long maxFailed = Long.getLong("loadtest.maxFailed", 0L);
    private final Duration pollEvery = Duration.ofMillis(Long.getLong("loadtest.pollMillis", POLL_EVERY_MILLIS));
    private final long maxPolls = SETTLE_TIMEOUT.toMillis() / pollEvery.toMillis();
    private final int p95Millis = Integer.getInteger("loadtest.p95Millis", 2_000);

    private final AtomicReference<@Nullable Arena> arena = new AtomicReference<>();

    private record Arena(String eventId, String ayseToken, String johnToken) {}

    private final HttpProtocolBuilder protocol =
            http.baseUrl(baseUrl).acceptHeader("application/json").acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(token("orhan"), token("ayse"), token("john"))
            .exec(http("kaynak")
                    .post("/api/v1/resources")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody("{\"name\":\"Yük Alanı\",\"sections\":[{\"code\":\"SAHA\",\"capacity\":" + CAPACITY
                            + "}]}"))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("resourceId")))
            .exec(http("etkinlik")
                    .post("/api/v1/events")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody(session ->
                            """
                            {"name":"Yük","resourceId":"%s","startsAt":"%s","endsAt":"%s",\
                            "prices":[{"section":"SAHA","amount":100,"currency":"TRY"}]}""".formatted(session.getString("resourceId"), aMonthFromNow(0), aMonthFromNow(2))))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("eventId")))
            .exec(http("yayınla")
                    .post("/api/v1/events/#{eventId}/publish")
                    .header("Authorization", "Bearer #{orhan}")
                    .check(status().is(200)))
            .exec(session -> {
                arena.set(new Arena(saved(session, "eventId"), saved(session, "ayse"), saved(session, "john")));
                return session;
            });

    private final ScenarioBuilder booker = scenario("rezervasyon yapan")
            .exec(this::enterArena)
            .exitHereIfFailed()
            .exec(http(HOLD)
                    .post("/api/v1/events/#{eventId}/sections/SAHA/holds")
                    .header("Authorization", "Bearer #{token}")
                    .body(StringBody("{\"quantity\":1}"))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("holdId")))
            .exitHereIfFailed()
            .exec(http(BOOK)
                    .post("/api/v1/bookings")
                    .header("Authorization", "Bearer #{token}")
                    .body(StringBody("""
                            {"kind":"QUANTITY","holdId":"#{holdId}","eventId":"#{eventId}","section":"SAHA"}"""))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("bookingId")))
            .exitHereIfFailed()
            .exec(session -> session.set("idempotencyKey", UUID.randomUUID().toString()))
            // Grubun süresi (bekleme dahil) ödeme isteğinden sonucun görüldüğü sorguya kadar: koreografinin uçtan
            // uca süresi, sorgu aralığının çözünürlüğüyle (ADR-0074).
            .group(SETTLED)
            .on(exec(http(PAY)
                            .post("/api/v1/bookings/#{bookingId}/payment")
                            .header("Authorization", "Bearer #{token}")
                            .header("Idempotency-Key", "#{idempotencyKey}")
                            .body(StringBody("{\"paymentMethod\":\"card\"}"))
                            .asJson()
                            .check(status().is(202), jmesPath("status").saveAs("bookingStatus")))
                    .exitHereIfFailed()
                    // Koreografi (ADR-0074): sonuç olaylarla gelir, istemci rezervasyonu sorgular.
                    .asLongAs(session -> "PAYING".equals(session.getString("bookingStatus")), "poll")
                    .on(exec(session -> session.getInt("poll") >= maxPolls ? session.markAsFailed() : session)
                            .exitHereIfFailed()
                            .pause(pollEvery)
                            .exec(http(POLL)
                                    .get("/api/v1/bookings/#{bookingId}")
                                    .header("Authorization", "Bearer #{token}")
                                    .check(status().is(200), jmesPath("status").saveAs("bookingStatus"))))
                    .exec(session ->
                            "CONFIRMED".equals(session.getString("bookingStatus")) ? session : session.markAsFailed()));

    private final ScenarioBuilder refresher = scenario("yenileyici")
            .exec(token("ayse"), token("john"))
            .exec(session -> {
                arena.updateAndGet(current -> current == null
                        ? null
                        : new Arena(current.eventId(), saved(session, "ayse"), saved(session, "john")));
                return session;
            });

    {
        int total = rampSeconds + seconds;
        setUp(setup.injectOpen(atOnceUsers(1))
                        .andThen(
                                booker.injectOpen(
                                        rampUsersPerSec(1).to(rate).during(rampSeconds),
                                        constantUsersPerSec(rate).during(seconds)),
                                refresher.injectOpen(constantUsersPerSec(1.0 / TOKEN_REFRESH_SECONDS)
                                        .during(total))))
                .protocols(protocol)
                .assertions(
                        global().failedRequests().count().lte(maxFailed),
                        details(HOLD).responseTime().percentile(95.0).lt(p95Millis),
                        details(BOOK).responseTime().percentile(95.0).lt(p95Millis),
                        details(SETTLED, PAY).responseTime().percentile(95.0).lt(p95Millis),
                        details(SETTLED, POLL).responseTime().percentile(95.0).lt(p95Millis));
    }

    private Session enterArena(Session session) {
        var current = arena.get();
        if (current == null) {
            return session.markAsFailed();
        }
        return session.set("eventId", current.eventId())
                .set("token", session.userId() % 2 == 0 ? current.ayseToken() : current.johnToken());
    }

    private static String saved(Session session, String key) {
        return Objects.requireNonNull(session.getString(key), key);
    }

    private ChainBuilder token(String username) {
        return exec(http("token: " + username)
                .post(tokenUrl)
                .formParam("grant_type", "password")
                .formParam("client_id", "reservation-dev-cli")
                .formParam("username", username)
                .formParam("password", "test")
                .check(status().is(200), jmesPath("access_token").saveAs(username)));
    }

    private static String aMonthFromNow(int hours) {
        return Instant.now()
                .plus(30, ChronoUnit.DAYS)
                .plus(hours, ChronoUnit.HOURS)
                .truncatedTo(ChronoUnit.HOURS)
                .toString();
    }
}
