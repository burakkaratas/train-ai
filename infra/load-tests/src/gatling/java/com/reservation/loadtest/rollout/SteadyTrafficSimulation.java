package com.reservation.loadtest.rollout;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jmesPath;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Session;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Sürekli, düzgün yük (ADR-0068): rollout, canary geçişi ve geri dönüş sürerken gateway üzerinden okuma istekleri; bir
 * tanesi bile düşmemeli. Yük hafif ve sabittir ({@code loadtest.rate} kullanıcı/s, {@code loadtest.seconds} s), ölçülen
 * şey gecikme değil kesintidir: kapanan kopyanın yarım bıraktığı, Envoy'un hâlâ eski uca yolladığı ya da yeni kopyanın
 * ısınmadan aldığı istek burada KO olur.
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): token'lar, iki slotlu bir kaynak, yayınlanmış bir etkinlik.
 *   <li><b>Okuyucu</b> (sabit hız): etkinlik listesi, etkinlik ve slot listesi; gateway → inventory. Her istek 200.
 *   <li><b>Tutucu</b> (hızın onda biri): ikinci slotu tutmayı dener; ilk tutan 201, sonrakiler 409 (INV-BUS-0011): yazma
 *       yolu da (Redis betiği, veritabanı) kesinti sırasında çalışır.
 *   <li><b>Yenileyici</b> (dört dakikada bir): okuyucu ve tutucunun belirteçlerini tazeler; Keycloak erişim belirteci beş
 *       dakika yaşar, on dakikalık koşuda yenilenmezse beşinci dakikadan sonra her istek 401 olur ve kesinti sanılır.
 * </ol>
 *
 * <p>Koşunun kendisi kesintiyi yapmaz: betik ({@code infra/k8s/rollout-measure.sh}) Gatling sürerken rollout'u ve canary
 * geçişini çalıştırır, sonucu Gatling'in raporundan okur. Doğrulamalar: başarısız istek {@code loadtest.maxFailed}'dan çok
 * değil (varsayılan 0), okuma p99'u {@code loadtest.p99Millis}'in altında.
 *
 * <p>Ayarlar ({@code -Ploadtest.xxx=...}): {@code baseUrl} (gateway, varsayılan {@value #DEFAULT_BASE_URL}),
 * {@code tokenUrl}, {@code rate} (varsayılan 20), {@code seconds} (varsayılan 300), {@code maxFailed}, {@code p99Millis}.
 */
public final class SteadyTrafficSimulation extends Simulation {

    static final String DEFAULT_BASE_URL = "http://localhost:8080";
    static final String DEFAULT_TOKEN_URL = "http://localhost:8180/realms/reservation/protocol/openid-connect/token";

    static final String LIST = "okuyucu: etkinlikler";
    static final String EVENT = "okuyucu: etkinlik";
    static final String SLOTS = "okuyucu: slotlar";
    static final String HOLD = "tutucu: slotu tut";

    /** Belirteç yenileme aralığı (s); Keycloak realm'inde erişim belirteci 300 s. */
    static final int TOKEN_REFRESH_SECONDS = 240;

    private final String baseUrl = System.getProperty("loadtest.baseUrl", DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", DEFAULT_TOKEN_URL);
    private final int rate = Integer.getInteger("loadtest.rate", 20);
    private final int seconds = Integer.getInteger("loadtest.seconds", 300);
    private final long maxFailed = Long.getLong("loadtest.maxFailed", 0L);
    private final int p99Millis = Integer.getInteger("loadtest.p99Millis", 2_000);

    private final AtomicReference<@Nullable Arena> arena = new AtomicReference<>();

    private record Arena(String eventId, String slotId, String ayseToken, String johnToken) {}

    private final HttpProtocolBuilder protocol =
            http.baseUrl(baseUrl).acceptHeader("application/json").acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(token("orhan"), token("ayse"), token("john"))
            .exec(http("kaynak")
                    .post("/api/v1/resources")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody("""
                            {"name":"Rollout Sahnesi","sections":[{"code":"A","rows":[{"label":"1","slots":2}]}]}"""))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("resourceId")))
            .exec(http("etkinlik")
                    .post("/api/v1/events")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody(session ->
                            """
                            {"name":"Rollout","resourceId":"%s","startsAt":"%s","endsAt":"%s",\
                            "prices":[{"section":"A","amount":100,"currency":"TRY"}]}""".formatted(session.getString("resourceId"), aMonthFromNow(0), aMonthFromNow(2))))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("eventId")))
            .exec(http("yayınla")
                    .post("/api/v1/events/#{eventId}/publish")
                    .header("Authorization", "Bearer #{orhan}")
                    .check(status().is(200)))
            .exec(http("slot")
                    .get("/api/v1/events/#{eventId}/sections/A/slots")
                    .header("Authorization", "Bearer #{ayse}")
                    .check(status().is(200), jmesPath("slots[1].id").saveAs("slotId")))
            .exec(session -> {
                arena.set(new Arena(
                        saved(session, "eventId"),
                        saved(session, "slotId"),
                        saved(session, "ayse"),
                        saved(session, "john")));
                return session;
            });

    private final ScenarioBuilder reader = scenario("okuyucu")
            .exec(this::enterArena)
            .exitHereIfFailed()
            .exec(http(LIST)
                    .get("/api/v1/events")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200)))
            .exec(http(EVENT)
                    .get("/api/v1/events/#{eventId}")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200)))
            .exec(http(SLOTS)
                    .get("/api/v1/events/#{eventId}/sections/A/slots")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200)));

    private final ScenarioBuilder holder = scenario("tutucu")
            .exec(this::enterArena)
            .exitHereIfFailed()
            .exec(http(HOLD)
                    .post("/api/v1/events/#{eventId}/holds")
                    .header("Authorization", "Bearer #{token}")
                    .body(StringBody("{\"slotIds\":[\"#{slotId}\"]}"))
                    .asJson()
                    .check(status().in(201, 409))
                    .checkIf((response, session) -> response.status().code() == 409)
                    .then(jmesPath("errorCode").is("INV-BUS-0011")));

    private final ScenarioBuilder refresher = scenario("yenileyici")
            .exec(token("ayse"), token("john"))
            .exec(session -> {
                arena.updateAndGet(current -> current == null
                        ? null
                        : new Arena(
                                current.eventId(), current.slotId(), saved(session, "ayse"), saved(session, "john")));
                return session;
            });

    {
        setUp(setup.injectOpen(atOnceUsers(1))
                        .andThen(
                                reader.injectOpen(constantUsersPerSec(rate).during(seconds)),
                                holder.injectOpen(constantUsersPerSec(Math.max(1, rate / 10))
                                        .during(seconds)),
                                refresher.injectOpen(constantUsersPerSec(1.0 / TOKEN_REFRESH_SECONDS)
                                        .during(seconds))))
                .protocols(protocol)
                .assertions(
                        global().failedRequests().count().lte(maxFailed),
                        details(LIST).responseTime().percentile(99.0).lt(p99Millis),
                        details(SLOTS).responseTime().percentile(99.0).lt(p99Millis));
    }

    private Session enterArena(Session session) {
        var current = arena.get();
        if (current == null) {
            return session.markAsFailed();
        }
        return session.set("eventId", current.eventId())
                .set("slotId", current.slotId())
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
