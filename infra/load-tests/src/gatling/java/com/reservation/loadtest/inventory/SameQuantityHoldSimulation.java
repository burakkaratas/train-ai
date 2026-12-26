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
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * {@value #DEFAULT_PLACES} yerlik ayakta bölüme aynı anda {@value #DEFAULT_USERS} istek, her biri 1 adet (ADR-0040):
 * tam {@value #DEFAULT_PLACES}'si tutar, geri kalanı 409 alır. Slottaki yarışın ({@link SameSlotHoldSimulation}) adet
 * karşılığı: orada "tek kazanan", burada "kapasite kadar kazanan, bir fazlası değil".
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): token'lar; iki ayakta bölümlü bir kaynak (yarış için SAHA, ısınma için
 *       büyük ISINMA), yayınlanmış bir etkinlik.
 *   <li><b>Isınma</b>: aynı istek ISINMA bölümüne, sonra yarışın provası ({@code loadtest.rehearsals} kez aynı anda
 *       {@code loadtest.users} istek, #79); JIT soğukken ve ilk patlamada ölçülmesin. Eşiklere girmez.
 *   <li><b>Yarış</b> ({@code loadtest.users} kullanıcı, hepsi aynı anda): her biri SAHA'dan 1 adet ister. Yanıt ya
 *       201 ya da INV-BUS-0017 ile 409; başka her şey başarısızdır.
 *   <li><b>Kazanan</b>: 201 alan her kullanıcı bölümün durumunu okur. Bu istek tam {@code loadtest.places} kez
 *       çalışmalı: bir eksik yer boşa gitti, bir fazla fazla satış demektir.
 *   <li><b>Seyirci</b>: yarışla birlikte etkinliği okur; tutma isteği veritabanı bağlantısını elinde tutuyorsa
 *       yavaşlar (ADR-0033).
 * </ol>
 *
 * <p>Redis kapalıyken de aynı kural geçer: tutma {@code pool_hold} tablosuna, sayım satır kilidiyle sıraya girer.
 * Ayarlar {@link SameSlotHoldSimulation} ile aynı; ek olarak {@code loadtest.places} (SAHA'nın kapasitesi, varsayılan
 * {@value #DEFAULT_PLACES}).
 */
public final class SameQuantityHoldSimulation extends Simulation {

    static final int DEFAULT_USERS = 500;
    static final int DEFAULT_PLACES = 20;

    static final String WARM_UP = "ısınma: adet tut";
    static final String HOLD = "havuzdan 1 adet tut";
    static final String WINNER = "kazanan bölümü okur";
    static final String BYSTANDER = "seyirci etkinliği okur";

    /** Provalar arası bekleme: önceki patlamanın yanıtları dönsün. */
    static final Duration REHEARSAL_PAUSE = Duration.ofSeconds(2);

    private final String baseUrl = System.getProperty("loadtest.baseUrl", SameSlotHoldSimulation.DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", SameSlotHoldSimulation.DEFAULT_TOKEN_URL);
    private final int users = Integer.getInteger("loadtest.users", DEFAULT_USERS);
    private final int places = Integer.getInteger("loadtest.places", DEFAULT_PLACES);
    private final int warmupRate = Integer.getInteger("loadtest.warmupRate", 50);
    private final int warmupSeconds = Integer.getInteger("loadtest.warmupSeconds", 10);
    private final int rehearsals = Integer.getInteger("loadtest.rehearsals", 3);
    private final int p95Millis = Integer.getInteger("loadtest.p95Millis", 1_500);
    private final int maxMillis = Integer.getInteger("loadtest.maxMillis", 3_000);
    private final int bystanders = Integer.getInteger("loadtest.bystanders", 50);
    private final int bystanderP95Millis = Integer.getInteger("loadtest.bystanderP95Millis", 1_500);

    /** Hazırlığın sonucu. Senaryolar oturum paylaşmaz; yarıştaki kullanıcılar değerleri buradan alır. */
    private final AtomicReference<@Nullable Arena> arena = new AtomicReference<>();

    private record Arena(String eventId, String ayseToken, String johnToken) {}

    private final HttpProtocolBuilder protocol =
            http.baseUrl(baseUrl).acceptHeader("application/json").acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(token("orhan"), token("ayse"), token("john"))
            .exec(http("kaynak")
                    .post("/api/v1/resources")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody("""
                            {"name":"Yük Testi Alanı","sections":[{"code":"SAHA","capacity":%s},\
                            {"code":"ISINMA","capacity":50000}]}""".formatted(String.valueOf(places))))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("resourceId")))
            .exec(http("etkinlik")
                    .post("/api/v1/events")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody(session ->
                            """
                            {"name":"Yük Testi","resourceId":"%s","startsAt":"%s","endsAt":"%s",\
                            "prices":[{"section":"SAHA","amount":300,"currency":"TRY"},\
                            {"section":"ISINMA","amount":1,"currency":"TRY"}]}""".formatted(session.getString("resourceId"), aMonthFromNow(0), aMonthFromNow(2))))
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

    private final ScenarioBuilder warmUp =
            scenario("ısınma").exec(this::enterArena).exitHereIfFailed().exec(hold(WARM_UP, "ISINMA"));

    private final ScenarioBuilder race = scenario("yarış")
            .exec(this::enterArena)
            .exitHereIfFailed()
            .exec(hold(HOLD, "SAHA"))
            .doIf(session -> session.getInt("status") == 201)
            .then(http(WINNER)
                    .get("/api/v1/events/#{eventId}/sections/SAHA/availability")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200)));

    private final ScenarioBuilder bystander = scenario("seyirci")
            .exec(this::enterArena)
            .exitHereIfFailed()
            .pause(Duration.ofMillis(300))
            .exec(http(BYSTANDER)
                    .get("/api/v1/events/#{eventId}")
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
                        // Kapasite kadar kazanan: ne eksik ne fazla.
                        details(WINNER).allRequests().count().is((long) places),
                        details(HOLD).responseTime().percentile(95.0).lt(p95Millis),
                        details(HOLD).responseTime().max().lt(maxMillis),
                        details(BYSTANDER).responseTime().percentile(95.0).lt(bystanderP95Millis));
    }

    /** Hazırlığın sonucunu oturuma koyar. Tek ve çift kullanıcılar farklı müşteridir: Ayşe ve John. */
    private Session enterArena(Session session) {
        var current = arena.get();
        if (current == null) {
            return session.markAsFailed();
        }
        return session.set("eventId", current.eventId())
                .set("token", session.userId() % 2 == 0 ? current.ayseToken() : current.johnToken());
    }

    /** 1 adet tutma isteği: yanıt ya 201 ya da INV-BUS-0017 ile 409. Durum kodu oturuma yazılır. */
    private static ChainBuilder hold(String name, String section) {
        return exec(http(name)
                .post("/api/v1/events/#{eventId}/sections/" + section + "/holds")
                .header("Authorization", "Bearer #{token}")
                .body(StringBody("{\"quantity\":1}"))
                .asJson()
                .check(status().in(201, 409).saveAs("status"))
                .checkIf((response, session) -> response.status().code() == 409)
                .then(jmesPath("errorCode").is("INV-BUS-0017")));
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

    /** Geliştirme kullanıcısının (infra/keycloak/reservation-realm.json) token'ı, kullanıcının adıyla oturuma yazılır. */
    private ChainBuilder token(String username) {
        return exec(http("token: " + username)
                .post(tokenUrl)
                .formParam("grant_type", "password")
                .formParam("client_id", "reservation-dev-cli")
                .formParam("username", username)
                .formParam("password", "test")
                .check(status().is(200), jmesPath("access_token").saveAs(username)));
    }

    /** Etkinlik gelecekte olmalı; saat başı. {@code hours}: o kadar saat sonrası (bitiş için). */
    private static String aMonthFromNow(int hours) {
        return Instant.now()
                .plus(30, ChronoUnit.DAYS)
                .plus(hours, ChronoUnit.HOURS)
                .truncatedTo(ChronoUnit.HOURS)
                .toString();
    }
}
