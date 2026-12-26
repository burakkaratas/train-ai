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
 * Aynı slota aynı anda {@value #DEFAULT_USERS} istek (ADR-0032, ADR-0033): yalnızca biri tutar, geri kalanı 409 alır.
 *
 * <p>Bölümler art arda çalışır; yarış ve seyirci aynı anda:
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): Keycloak'tan token'lar, iki slotlu bir kaynak, yayınlanmış bir etkinlik. Her
 *       koşu kendi etkinliğini kurar: önceki koşunun tutuşu sonucu bozmaz.
 *   <li><b>Isınma</b> (saniyede {@code loadtest.warmupRate} istek, {@code loadtest.warmupSeconds} saniye): aynı
 *       istek ikinci slota. Yeni açılmış servisin JIT'i soğuktur; yarış soğuk sunucuda ölçülürse p95 yaklaşık 500 ms daha
 *       kötü çıkıyordu. Üretimde satış açıldığında servis çoktan ısınmıştır. Ardından yarışın provası: {@code
 *       loadtest.rehearsals} kez (varsayılan 3) aynı anda {@code loadtest.users} istek yine ikinci slota; yarışın anlık
 *       yükünü (iş parçacıkları, havuz bağlantıları, yığın) ölçümden önce yaşatır (#79). Isınma istekleri eşiklere girmez.
 *   <li><b>Yarış</b> ({@code loadtest.users} kullanıcı, hepsi aynı anda): her biri aynı slotu tutmaya çalışır. Yanıt
 *       ya 201 ya da INV-BUS-0011 ile 409 olmalıdır; başka her şey (5xx, zaman aşımı, başka bir hata kodu) başarısızdır.
 *   <li><b>Kazanan</b>: 201 alan kullanıcı slotu bölüm listesinde HELD görmelidir.
 *   <li><b>Seyirci</b> ({@code loadtest.bystanders} kullanıcı, yarışla birlikte, 300 ms sonra): etkinliği okur. Bu istek
 *       Redis'e gitmez; yarış sürerken yavaşlarsa tutma istekleri veritabanı bağlantılarını elinde tutuyordur. Redis
 *       kapalıyken her tutma 1 saniyelik komut süresini bekler; o sırada bağlantı tutulsaydı havuz park eder, seyirci
 *       de beklerdi (ADR-0033).
 * </ol>
 *
 * <p>"Tam bir kazanan" bir sayım doğrulamasıdır: kazanan isteği ({@value #WINNER}) tam bir kez çalışmalıdır. Hiç
 * kazanan yoksa sıfır, iki kazanan varsa iki kez çalışır; ikisi de koşuyu kırar.
 *
 * <p>Ayarlar ({@code -Ploadtest.xxx=...}, build-logic reservation.load-test sistem özelliğine çevirir):
 *
 * <ul>
 *   <li>{@code loadtest.baseUrl}: inventory-service, varsayılan {@value #DEFAULT_BASE_URL}
 *   <li>{@code loadtest.tokenUrl}: Keycloak token uç noktası, varsayılan {@value #DEFAULT_TOKEN_URL}
 *   <li>{@code loadtest.users}: aynı anda gelen istek sayısı, varsayılan {@value #DEFAULT_USERS}
 *   <li>{@code loadtest.warmupRate}, {@code loadtest.warmupSeconds}: ısınma, varsayılan saniyede 50 istek, 10 saniye;
 *       {@code loadtest.rehearsals}: yarışın provası, varsayılan 3 (0 kapatır)
 *   <li>{@code loadtest.p95Millis}, {@code loadtest.maxMillis}: tutma isteğinin gecikme eşikleri
 *   <li>{@code loadtest.bystanders}, {@code loadtest.bystanderP95Millis}: seyirci sayısı ve gecikme eşiği
 * </ul>
 */
public final class SameSlotHoldSimulation extends Simulation {

    static final String DEFAULT_BASE_URL = "http://localhost:8081";
    static final String DEFAULT_TOKEN_URL = "http://localhost:8180/realms/reservation/protocol/openid-connect/token";
    static final int DEFAULT_USERS = 500;

    static final String WARM_UP = "ısınma: slotu tut";
    static final String HOLD = "slotu tut";
    static final String WINNER = "kazanan slotu HELD görür";
    static final String BYSTANDER = "seyirci etkinliği okur";

    /** Provalar arası bekleme: önceki patlamanın yanıtları dönsün. */
    static final Duration REHEARSAL_PAUSE = Duration.ofSeconds(2);

    private final String baseUrl = System.getProperty("loadtest.baseUrl", DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", DEFAULT_TOKEN_URL);
    private final int users = Integer.getInteger("loadtest.users", DEFAULT_USERS);
    private final int warmupRate = Integer.getInteger("loadtest.warmupRate", 50);
    private final int warmupSeconds = Integer.getInteger("loadtest.warmupSeconds", 10);
    private final int rehearsals = Integer.getInteger("loadtest.rehearsals", 3);
    private final int p95Millis = Integer.getInteger("loadtest.p95Millis", 1_500);
    private final int maxMillis = Integer.getInteger("loadtest.maxMillis", 3_000);
    private final int bystanders = Integer.getInteger("loadtest.bystanders", 50);
    private final int bystanderP95Millis = Integer.getInteger("loadtest.bystanderP95Millis", 1_500);

    /** Hazırlığın sonucu. Senaryolar oturum paylaşmaz; yarıştaki kullanıcılar değerleri buradan alır. */
    private final AtomicReference<@Nullable Arena> arena = new AtomicReference<>();

    private record Arena(String eventId, String slotId, String warmupSlotId, String ayseToken, String johnToken) {}

    private final HttpProtocolBuilder protocol = http.baseUrl(baseUrl)
            .acceptHeader("application/json")
            // Hata mesajları Türkçe gelsin diye; token'daki dil (ADR-0017) yine önce gelir.
            .acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(token("orhan"), token("ayse"), token("john"))
            .exec(http("kaynak")
                    .post("/api/v1/resources")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody("""
                            {"name":"Yük Testi Sahnesi","sections":[{"code":"A","rows":[{"label":"1","slots":2}]}]}"""))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("resourceId")))
            .exec(http("etkinlik")
                    .post("/api/v1/events")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody(session ->
                            """
                            {"name":"Yük Testi","resourceId":"%s","startsAt":"%s","endsAt":"%s",\
                            "prices":[{"section":"A","amount":200,"currency":"TRY"}]}""".formatted(session.getString("resourceId"), aMonthFromNow(0), aMonthFromNow(2))))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("eventId")))
            .exec(http("yayınla")
                    .post("/api/v1/events/#{eventId}/publish")
                    .header("Authorization", "Bearer #{orhan}")
                    .check(status().is(200)))
            .exec(http("slot")
                    .get("/api/v1/events/#{eventId}/sections/A/slots")
                    .header("Authorization", "Bearer #{ayse}")
                    .check(
                            status().is(200),
                            jmesPath("slots[0].id").saveAs("slotId"),
                            jmesPath("slots[1].id").saveAs("warmupSlotId")))
            .exec(session -> {
                arena.set(new Arena(
                        saved(session, "eventId"),
                        saved(session, "slotId"),
                        saved(session, "warmupSlotId"),
                        saved(session, "ayse"),
                        saved(session, "john")));
                return session;
            });

    private final ScenarioBuilder warmUp =
            scenario("ısınma").exec(this::enterArena).exitHereIfFailed().exec(hold(WARM_UP, "warmupSlotId"));

    private final ScenarioBuilder race = scenario("yarış")
            .exec(this::enterArena)
            .exitHereIfFailed()
            .exec(hold(HOLD, "slotId"))
            .doIf(session -> session.getInt("status") == 201)
            .then(http(WINNER)
                    .get("/api/v1/events/#{eventId}/sections/A/slots")
                    .header("Authorization", "Bearer #{token}")
                    .check(status().is(200), jmesPath("slots[0].status").is("HELD")));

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
                        // Hazırlık ve ısınma dahil hiçbir istek başarısız olmadı: her yarış yanıtı 201 ya da doğru 409.
                        global().failedRequests().count().is(0L),
                        details(HOLD).allRequests().count().is((long) users),
                        // Tam bir kazanan.
                        details(WINNER).allRequests().count().is(1L),
                        details(HOLD).responseTime().percentile(95.0).lt(p95Millis),
                        details(HOLD).responseTime().max().lt(maxMillis),
                        details(BYSTANDER).responseTime().percentile(95.0).lt(bystanderP95Millis));
    }

    /** Hazırlığın sonucunu oturuma koyar. Tek ve çift kullanıcılar farklı müşteridir: Ayşe ve John. */
    private Session enterArena(Session session) {
        var current = arena.get();
        if (current == null) {
            // Hazırlık kırıldı; onun başarısız isteği zaten koşuyu kırar. Yarış boşuna çalışmasın.
            return session.markAsFailed();
        }
        return session.set("eventId", current.eventId())
                .set("slotId", current.slotId())
                .set("warmupSlotId", current.warmupSlotId())
                .set("token", session.userId() % 2 == 0 ? current.ayseToken() : current.johnToken());
    }

    /**
     * Slotu tutma isteği: yanıt ya 201 ya da INV-BUS-0011 ile 409. Durum kodu oturuma yazılır; kazananı yarış seçer.
     */
    private static ChainBuilder hold(String name, String slotKey) {
        return exec(http(name)
                .post("/api/v1/events/#{eventId}/holds")
                .header("Authorization", "Bearer #{token}")
                .body(StringBody("{\"slotIds\":[\"#{" + slotKey + "}\"]}"))
                .asJson()
                .check(status().in(201, 409).saveAs("status"))
                .checkIf((response, session) -> response.status().code() == 409)
                .then(jmesPath("errorCode").is("INV-BUS-0011")));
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

    /** Önceki bir adımın saveAs ile yazdığı değer. O adımın denetimi tutmasaydı kullanıcı buraya gelmezdi. */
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

    /** Etkinlik gelecekte olmalı (INV-VAL); saat başı, saniyesiz. {@code hours}: o kadar saat sonrası (bitiş için). */
    private static String aMonthFromNow(int hours) {
        return Instant.now()
                .plus(30, ChronoUnit.DAYS)
                .plus(hours, ChronoUnit.HOURS)
                .truncatedTo(ChronoUnit.HOURS)
                .toString();
    }
}
