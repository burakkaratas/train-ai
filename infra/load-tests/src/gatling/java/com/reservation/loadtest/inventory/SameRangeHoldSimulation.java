package com.reservation.loadtest.inventory;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jmesPath;
import static io.gatling.javaapi.core.CoreDsl.nothingFor;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.OpenInjectionStep;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Session;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Aynı odanın aynı saatine aynı anda {@value #DEFAULT_USERS} istek (ADR-0037): yalnızca biri tutar, geri kalanı 409 alır.
 * Slot tutmasının ({@link SameSlotHoldSimulation}) aralık karşılığı; kural Redis'te değil, PostgreSQL'in dışlama
 * kısıtında. Soru: tablo bu yarışı kaldırır mı, yoksa aralık tutması da Redis'e mi taşınmalı (ADR-0034)?
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): token'lar, iki kiralanabilir oda (yarış ve ısınma için). Her koşu kendi odalarını
 *       kurar: önceki koşunun tutmaları sonucu bozmaz.
 *   <li><b>Isınma</b> (saniyede {@code loadtest.warmupRate} istek, {@code loadtest.warmupSeconds} saniye): ısınma
 *       odasında her istek ayrı bir saati tutar, hepsi 201; sonra yarışın provası ({@code loadtest.rehearsals} kez aynı
 *       anda {@code loadtest.users} istek, yine ayrı saatler, #79). JIT ısınır, ilk patlama yaşanır; eşiklere girmez.
 *   <li><b>Yarış</b> ({@code loadtest.users} kullanıcı, hepsi aynı anda): hepsi yarış odasının aynı iki saatini ister.
 *       Yanıt ya 201 ya da INV-BUS-0013 ile 409; başka her şey (5xx, kilitlenme, zaman aşımı) başarısızdır.
 *   <li><b>Kazanan</b>: 201 alan, odanın programında tutmayı ({@code HOLD}) görmelidir.
 *   <li><b>Seyirci</b> ({@code loadtest.bystanders} kullanıcı, yarışla birlikte, 300 ms sonra): odayı okur. Tutma
 *       istekleri bağlantıları uzun tutarsa seyirci de bekler.
 * </ol>
 *
 * <p>Ayarlar {@link SameSlotHoldSimulation} ile aynı ({@code loadtest.baseUrl}, {@code loadtest.tokenUrl},
 * {@code loadtest.users}, {@code loadtest.warmupRate}, {@code loadtest.warmupSeconds}, {@code loadtest.p95Millis},
 * {@code loadtest.maxMillis}, {@code loadtest.bystanders}, {@code loadtest.bystanderP95Millis}).
 */
public final class SameRangeHoldSimulation extends Simulation {

    static final int DEFAULT_USERS = 500;

    static final String WARM_UP = "ısınma: saati tut";
    static final String HOLD = "aynı saati tut";
    static final String WINNER = "kazanan programda HOLD görür";
    static final String BYSTANDER = "seyirci odayı okur";

    /** Saati 400 TRY, 30 dakikalık adım, 30 dakika - 8 saat, hazırlık yok. */
    private static String roomBody(String name) {
        return """
            {"name":"%s","turnoverMinutes":0,"rental":{"hourlyPrice":{"amount":400,"currency":"TRY"},\
            "incrementMinutes":30,"minMinutes":30,"maxMinutes":480}}""".formatted(name);
    }

    /** Provalar arası bekleme: önceki patlamanın yanıtları dönsün. */
    static final Duration REHEARSAL_PAUSE = Duration.ofSeconds(2);

    private final String baseUrl = System.getProperty("loadtest.baseUrl", SameSlotHoldSimulation.DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", SameSlotHoldSimulation.DEFAULT_TOKEN_URL);
    private final int users = Integer.getInteger("loadtest.users", DEFAULT_USERS);
    private final int warmupRate = Integer.getInteger("loadtest.warmupRate", 50);
    private final int warmupSeconds = Integer.getInteger("loadtest.warmupSeconds", 10);
    private final int rehearsals = Integer.getInteger("loadtest.rehearsals", 3);
    private final int p95Millis = Integer.getInteger("loadtest.p95Millis", 1_500);
    private final int maxMillis = Integer.getInteger("loadtest.maxMillis", 3_000);
    private final int bystanders = Integer.getInteger("loadtest.bystanders", 50);
    private final int bystanderP95Millis = Integer.getInteger("loadtest.bystanderP95Millis", 1_500);

    /** Yarışın saati: 30 gün sonra, tam saat (UTC), iki saat. Isınma saatleri 60. günden başlar, çakışmaz. */
    private final Instant raceStart = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);

    private final Instant warmupStart = raceStart.plus(30, ChronoUnit.DAYS);
    private final AtomicInteger warmupHour = new AtomicInteger();

    private final AtomicReference<@Nullable Rooms> rooms = new AtomicReference<>();

    private record Rooms(String raceRoomId, String warmupRoomId, String ayseToken, String johnToken) {}

    private final HttpProtocolBuilder protocol =
            http.baseUrl(baseUrl).acceptHeader("application/json").acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(token("orhan"), token("ayse"), token("john"))
            .exec(room("yarış odası", "raceRoomId"), room("ısınma odası", "warmupRoomId"))
            .exec(session -> {
                rooms.set(new Rooms(
                        saved(session, "raceRoomId"),
                        saved(session, "warmupRoomId"),
                        saved(session, "ayse"),
                        saved(session, "john")));
                return session;
            });

    private final ScenarioBuilder warmUp = scenario("ısınma")
            .exec(this::enter)
            .exitHereIfFailed()
            .exec(session -> {
                // Her ısınma isteği ayrı bir saat: 60. günden başlayarak saat saat.
                Instant from = warmupStart.plus(warmupHour.getAndIncrement(), ChronoUnit.HOURS);
                return session.set("from", from.toString())
                        .set("to", from.plus(30, ChronoUnit.MINUTES).toString());
            })
            .exec(http(WARM_UP)
                    .post("/api/v1/resources/#{warmupRoomId}/holds")
                    .header("Authorization", "Bearer #{token}")
                    .body(StringBody("{\"from\":\"#{from}\",\"to\":\"#{to}\"}"))
                    .asJson()
                    .check(status().is(201)));

    private final ScenarioBuilder race = scenario("yarış")
            .exec(this::enter)
            .exitHereIfFailed()
            .exec(hold())
            .doIf(session -> session.getInt("status") == 201)
            .then(http(WINNER)
                    .get(session -> "/api/v1/resources/%s/schedule?from=%s&to=%s"
                            .formatted(session.getString("raceRoomId"), raceStart, raceStart.plus(1, ChronoUnit.DAYS)))
                    .header("Authorization", "Bearer #{token}")
                    .check(
                            status().is(200),
                            jmesPath("length(entries)").ofInt().is(1),
                            jmesPath("entries[0].kind").is("HOLD")));

    private final ScenarioBuilder bystander = scenario("seyirci")
            .exec(this::enter)
            .exitHereIfFailed()
            .pause(Duration.ofMillis(300))
            .exec(http(BYSTANDER)
                    .get("/api/v1/resources/#{raceRoomId}")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200)));

    {
        setUp(setup.injectOpen(atOnceUsers(1))
                        .andThen(warmUp.injectOpen(warmUpSteps()))
                        .andThen(race.injectOpen(atOnceUsers(users)), bystander.injectOpen(atOnceUsers(bystanders))))
                .protocols(protocol)
                .assertions(
                        global().failedRequests().count().is(0L),
                        details(HOLD).allRequests().count().is((long) users),
                        details(WINNER).allRequests().count().is(1L),
                        details(HOLD).responseTime().percentile(95.0).lt(p95Millis),
                        details(HOLD).responseTime().max().lt(maxMillis),
                        details(BYSTANDER).responseTime().percentile(95.0).lt(bystanderP95Millis));
    }

    /** Hazırlığın sonucunu oturuma koyar; tek ve çift kullanıcılar farklı müşteri. */
    private Session enter(Session session) {
        var current = rooms.get();
        if (current == null) {
            return session.markAsFailed();
        }
        return session.set("raceRoomId", current.raceRoomId())
                .set("warmupRoomId", current.warmupRoomId())
                .set("token", session.userId() % 2 == 0 ? current.ayseToken() : current.johnToken());
    }

    /** Yarış odasının aynı iki saati: yanıt ya 201 ya da INV-BUS-0013 ile 409. */
    private ChainBuilder hold() {
        String body = "{\"from\":\"%s\",\"to\":\"%s\"}".formatted(raceStart, raceStart.plus(2, ChronoUnit.HOURS));
        return exec(http(HOLD)
                .post("/api/v1/resources/#{raceRoomId}/holds")
                .header("Authorization", "Bearer #{token}")
                .body(StringBody(body))
                .asJson()
                .check(status().in(201, 409).saveAs("status"))
                .checkIf((response, session) -> response.status().code() == 409)
                .then(jmesPath("errorCode").is("INV-BUS-0013")));
    }

    private static ChainBuilder room(String name, String key) {
        return exec(http("kaynak: " + name)
                .post("/api/v1/resources")
                .header("Authorization", "Bearer #{orhan}")
                .body(StringBody(roomBody("Yük Testi " + name)))
                .asJson()
                .check(status().is(201), jmesPath("id").saveAs(key)));
    }

    /**
     * Isınma iki parça: akış (saniyede {@code warmupRate} istek, {@code warmupSeconds} s) ve yarışın provası ({@code rehearsals}
     * kez aynı anda {@code users} istek ısınma hedefine, aralarında {@link #REHEARSAL_PAUSE}). Akış JIT'i ısıtır; prova
     * yarışın anlık yükünü (Tomcat'in iş parçacıkları, havuzların bağlantıları, yığının büyümesi) ölçümden önce yaşatır:
     * CI'da ilk simülasyonun tutma p95'i aynı işin dördüncüsünden 1,3-1,6 kat yüksek çıkıyordu (#79).
     */
    private List<OpenInjectionStep> warmUpSteps() {
        List<OpenInjectionStep> steps = new ArrayList<>();
        steps.add(constantUsersPerSec(warmupRate).during(warmupSeconds));
        for (int i = 0; i < rehearsals; i++) {
            steps.add(nothingFor(REHEARSAL_PAUSE));
            steps.add(atOnceUsers(users));
        }
        return steps;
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
}
