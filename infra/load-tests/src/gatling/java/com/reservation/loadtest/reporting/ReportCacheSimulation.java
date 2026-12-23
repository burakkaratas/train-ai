package com.reservation.loadtest.reporting;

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
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Raporların önbelleği (ADR-0085): aynı gelir raporu (isabet, Redis'ten) ile her istekte başka bir gün (ıskalama,
 * ClickHouse'tan) yan yana. İsabet ClickHouse'a gitmez: gecikmesi Redis'in ve servisin kendisi.
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): sağlayıcının (orhan) token'ı.
 *   <li><b>Isınma</b>: aynı rapor; JIT soğukken ölçülmesin, ilk istek önbelleği doldurur. Eşiklere girmez.
 *   <li><b>İsabet</b> (saniyede {@code loadtest.hitRate}): aynı gün, aynı kapsam.
 *   <li><b>Iskalama</b> (saniyede {@code loadtest.missRate}): her istek geçmişte başka bir gün; önbellekte yok.
 *       Hız okuyucunun kotasının altında (dakikada 1200 sorgu, gelir raporu istek başına iki sorgu, ADR-0079): kota
 *       aşılırsa ClickHouse reddeder (503 değil, 500), ölçülen önbellek değil kota olur.
 * </ol>
 *
 * <p>Ayarlar ({@code -Dloadtest.*}): {@code baseUrl} (reporting-service, varsayılan {@value #DEFAULT_BASE_URL}),
 * {@code tokenUrl}, {@code hitRate} (100), {@code missRate} (5), {@code seconds} (30), {@code hitP95Millis} (100),
 * {@code missP95Millis} (1000).
 */
public final class ReportCacheSimulation extends Simulation {

    static final String DEFAULT_BASE_URL = "http://localhost:8086";
    static final String DEFAULT_TOKEN_URL = "http://localhost:8180/realms/reservation/protocol/openid-connect/token";
    static final LocalDate DAY = LocalDate.parse("2026-12-24");

    static final String WARM_UP = "ısınma: gelir raporu";
    static final String HIT = "gelir raporu, önbellekte";
    static final String MISS = "gelir raporu, başka gün";

    private final String baseUrl = System.getProperty("loadtest.baseUrl", DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", DEFAULT_TOKEN_URL);
    private final int hitRate = Integer.getInteger("loadtest.hitRate", 100);
    private final int missRate = Integer.getInteger("loadtest.missRate", 5);
    private final int seconds = Integer.getInteger("loadtest.seconds", 30);
    private final int hitP95Millis = Integer.getInteger("loadtest.hitP95Millis", 100);
    private final int missP95Millis = Integer.getInteger("loadtest.missP95Millis", 1_000);

    /** Hazırlığın token'ı; senaryolar oturum paylaşmaz. */
    private final AtomicReference<@Nullable String> token = new AtomicReference<>();

    /** Iskalamanın günü: her istek bir gün geriye, hiçbiri önbellekte değil. */
    private final AtomicLong missDay = new AtomicLong();

    private final HttpProtocolBuilder protocol =
            http.baseUrl(baseUrl).acceptHeader("application/json").acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(http("token: orhan")
                    .post(tokenUrl)
                    .formParam("grant_type", "password")
                    .formParam("client_id", "reservation-dev-cli")
                    .formParam("username", "orhan")
                    .formParam("password", "test")
                    .check(status().is(200), jmesPath("access_token").saveAs("orhan")))
            .exec(session -> {
                token.set(session.getString("orhan"));
                return session;
            });

    private final ScenarioBuilder warmUp =
            scenario("ısınma").exec(this::withToken).exitHereIfFailed().exec(revenue(WARM_UP, DAY));

    private final ScenarioBuilder hit =
            scenario("isabet").exec(this::withToken).exitHereIfFailed().exec(revenue(HIT, DAY));

    private final ScenarioBuilder miss = scenario("ıskalama")
            .exec(this::withToken)
            .exitHereIfFailed()
            .exec(session -> {
                LocalDate day = DAY.minusDays(1 + missDay.getAndIncrement());
                return session.set("from", day.toString())
                        .set("to", day.plusDays(1).toString());
            })
            .exec(http(MISS)
                    .get("/api/v1/reports/revenue?from=#{from}&to=#{to}")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200)));

    {
        setUp(setup.injectOpen(atOnceUsers(1))
                        .andThen(warmUp.injectOpen(constantUsersPerSec(20).during(10)))
                        .andThen(
                                hit.injectOpen(constantUsersPerSec(hitRate).during(seconds)),
                                miss.injectOpen(constantUsersPerSec(missRate).during(seconds))))
                .protocols(protocol)
                .assertions(
                        global().failedRequests().count().is(0L),
                        details(HIT).responseTime().percentile(95.0).lt(hitP95Millis),
                        details(MISS).responseTime().percentile(95.0).lt(missP95Millis));
    }

    private Session withToken(Session session) {
        String current = token.get();
        return current == null ? session.markAsFailed() : session.set("token", current);
    }

    private static ChainBuilder revenue(String name, LocalDate day) {
        return exec(http(name)
                .get("/api/v1/reports/revenue?from=" + day + "&to=" + day.plusDays(1))
                .header("Authorization", "Bearer #{token}")
                .check(status().is(200)));
    }
}
