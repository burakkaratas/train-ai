package com.reservation.loadtest.booking;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.atOnceUsers;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.group;
import static io.gatling.javaapi.core.CoreDsl.jmesPath;
import static io.gatling.javaapi.core.CoreDsl.rampUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.Assertion;
import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.PopulationBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Session;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import io.gatling.javaapi.http.HttpRequestActionBuilder;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * Tam sistem yükü (ADR-0093): üç ayırma türü aynı anda, her biri kendi senaryosuyla, gateway üzerinden. Her kullanıcı
 * bir birim tutar, rezervasyonu açar, kartla öder ve onayı sorgular; ödeme saga-service'in orkestrasyonuyla (ADR-0076).
 * {@link BookingFlowSimulation} tek türün (adet) bağlantı havuzunu ölçer; bu simülasyon türlerin birbirine etkisini:
 * aynı inventory, booking, payment ve saga, aynı Kafka ve outbox, üç ayrı tutma yolu (slot Redis + tablo, adet sayaç,
 * aralık takvim).
 *
 * <ol>
 *   <li><b>Hazırlık</b> (1 kullanıcı): token'lar; slot için {@value #ROWS} × {@value #SLOTS_PER_ROW} slotluk bir
 *       sahne ve yayında etkinliği (slot kimlikleri bir kuyruğa), adet için {@value #CAPACITY} yerlik bir alan ve
 *       etkinliği, aralık için {@value #ROOMS} oda.
 *   <li><b>Isınma</b> (her tür için {@code loadtest.warmUpSeconds} s, saniyede 1 kullanıcı): aynı akış, istekleri
 *       sessiz ({@code silent()}) ve grupsuz: ne raporda ne eşiklerde. Soğuk JVM'lerde ödeme ve onayın p95'i ilk 15
 *       s'de 11 s, 45. s'ye kadar 2 s'nin üstünde, 60. s'den sonra 250 ms'nin altındaydı (gecelik CI, ADR-0093):
 *       ısınma bitince ölçüm başlar.
 *   <li><b>slot</b>, <b>adet</b>, <b>aralık</b> (açık model, her biri: {@code loadtest.rampSeconds} s'de 1'den
 *       {@code loadtest.rate}'e, sonra {@code loadtest.seconds} s sabit): tut (201), rezervasyon (201), öde (202, yeni
 *       {@code Idempotency-Key}), sonucu sorgula (CONFIRMED). Her slot kullanıcısı kuyruktan ayrı bir slot alır; her
 *       aralık kullanıcısı sıradaki odanın sıradaki saatini (60. günden başlayarak, bir saat): çakışma yok, ret yok.
 *   <li><b>Yenileyici</b> (dört dakikada bir): belirteçleri tazeler.
 * </ol>
 *
 * <p>Ayarlar ({@code -Ploadtest.xxx=...}): {@code baseUrl}, {@code tokenUrl}, {@code rate} (tür başına kullanıcı/s,
 * varsayılan 5), {@code warmUpSeconds} (varsayılan 60; 0 kapatır), {@code rampSeconds} (varsayılan 30), {@code seconds} (varsayılan 120), {@code maxFailed} (varsayılan
 * 0), {@code p95Millis} (her istek, varsayılan 2000), {@code settleP95Millis} (ödeme isteği ve onaya kadarki
 * sorguların toplamı; Gatling grubun eşiğinde beklemeyi saymaz, ADR-0091; varsayılan 3000), {@code pollMillis} (varsayılan {@value #POLL_EVERY_MILLIS}).
 */
public final class AllocationFlowSimulation extends Simulation {

    static final String HOLD = "tut";
    static final String BOOK = "rezervasyon";
    static final String PAY = "ödeme";
    static final String POLL = "sonucu sorgula";
    static final String SETTLED = "öde ve onay";
    static final String WARM_UP = "ısınma: ";
    static final long POLL_EVERY_MILLIS = 200;
    static final Duration SETTLE_TIMEOUT = Duration.ofSeconds(30);
    static final int TOKEN_REFRESH_SECONDS = 240;

    /** Sahnenin sırası ve sıra başına slot (sıra en çok 200, kaynak en çok 20 000; varsayılan koşu ~1 000 slot). */
    static final int ROWS = 20;

    static final int SLOTS_PER_ROW = 200;
    static final int CAPACITY = 50_000;
    /** Aralık kullanıcıları odalara sırayla dağılır: tek odada her tutma aynı takvimi kilitler. */
    static final int ROOMS = 10;

    private final String baseUrl = System.getProperty("loadtest.baseUrl", BookingFlowSimulation.DEFAULT_BASE_URL);
    private final String tokenUrl = System.getProperty("loadtest.tokenUrl", BookingFlowSimulation.DEFAULT_TOKEN_URL);
    private final int rate = Integer.getInteger("loadtest.rate", 5);
    private final int warmUpSeconds = Integer.getInteger("loadtest.warmUpSeconds", 60);
    private final int rampSeconds = Integer.getInteger("loadtest.rampSeconds", 30);
    private final int seconds = Integer.getInteger("loadtest.seconds", 120);
    private final long maxFailed = Long.getLong("loadtest.maxFailed", 0L);
    private final int p95Millis = Integer.getInteger("loadtest.p95Millis", 2_000);
    private final int settleP95Millis = Integer.getInteger("loadtest.settleP95Millis", 3_000);
    private final Duration pollEvery = Duration.ofMillis(Long.getLong("loadtest.pollMillis", POLL_EVERY_MILLIS));
    private final long maxPolls = SETTLE_TIMEOUT.toMillis() / pollEvery.toMillis();

    private final AtomicReference<@Nullable Stage> stage = new AtomicReference<>();
    private final ConcurrentLinkedQueue<String> freeSlots = new ConcurrentLinkedQueue<>();
    private final AtomicInteger rangeUsers = new AtomicInteger();
    private final Instant rangeStart = Instant.now().plus(60, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS);

    private record Stage(
            String slotEventId, String quantityEventId, List<String> roomIds, String ayseToken, String johnToken) {}

    private final HttpProtocolBuilder protocol =
            http.baseUrl(baseUrl).acceptHeader("application/json").acceptLanguageHeader("tr");

    private final ScenarioBuilder setup = scenario("hazırlık")
            .exec(token("orhan"), token("ayse"), token("john"))
            .exec(http("sahne")
                    .post("/api/v1/resources")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody(stageBody()))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("stageId")))
            .exec(event("slot etkinliği", "stageId", "A", 200, "slotEventId"))
            .exec(http("slotlar")
                    .get("/api/v1/events/#{slotEventId}/sections/A/slots")
                    .header("Authorization", "Bearer #{ayse}")
                    .check(status().is(200), jmesPath("slots[*].id").ofList().saveAs("slotIds")))
            .exec(http("alan")
                    .post("/api/v1/resources")
                    .header("Authorization", "Bearer #{orhan}")
                    .body(StringBody("{\"name\":\"Yük Alanı\",\"sections\":[{\"code\":\"SAHA\",\"capacity\":" + CAPACITY
                            + "}]}"))
                    .asJson()
                    .check(status().is(201), jmesPath("id").saveAs("fieldId")))
            .exec(event("adet etkinliği", "fieldId", "SAHA", 100, "quantityEventId"))
            .repeat(ROOMS, "room")
            .on(exec(http("oda")
                            .post("/api/v1/resources")
                            .header("Authorization", "Bearer #{orhan}")
                            .body(StringBody("""
                                    {"name":"Yük Odası #{room}","turnoverMinutes":0,"rental":{"hourlyPrice":\
                                    {"amount":400,"currency":"TRY"},"incrementMinutes":30,"minMinutes":30,\
                                    "maxMinutes":480}}"""))
                            .asJson()
                            .check(status().is(201), jmesPath("id").saveAs("roomId")))
                    .exec(session ->
                            session.set("roomIds", append(session.getList("roomIds"), saved(session, "roomId")))))
            .exec(session -> {
                freeSlots.addAll(session.getList("slotIds"));
                stage.set(new Stage(
                        saved(session, "slotEventId"),
                        saved(session, "quantityEventId"),
                        session.getList("roomIds"),
                        saved(session, "ayse"),
                        saved(session, "john")));
                return session;
            });

    private ScenarioBuilder slot(boolean warmUp) {
        return booker(
                "slot",
                warmUp,
                session -> {
                    String slotId = freeSlots.poll();
                    return slotId == null ? session.markAsFailed() : session.set("slotId", slotId);
                },
                name -> http(name)
                        .post("/api/v1/events/#{slotEventId}/holds")
                        .header("Authorization", "Bearer #{token}")
                        .body(StringBody("{\"slotIds\":[\"#{slotId}\"]}"))
                        .asJson()
                        .check(status().is(201), jmesPath("id").saveAs("holdId")),
                "{\"kind\":\"SLOT\",\"holdId\":\"#{holdId}\",\"eventId\":\"#{slotEventId}\"}");
    }

    private ScenarioBuilder quantity(boolean warmUp) {
        return booker(
                "adet",
                warmUp,
                session -> session,
                name -> http(name)
                        .post("/api/v1/events/#{quantityEventId}/sections/SAHA/holds")
                        .header("Authorization", "Bearer #{token}")
                        .body(StringBody("{\"quantity\":1}"))
                        .asJson()
                        .check(status().is(201), jmesPath("id").saveAs("holdId")),
                "{\"kind\":\"QUANTITY\",\"holdId\":\"#{holdId}\",\"eventId\":\"#{quantityEventId}\","
                        + "\"section\":\"SAHA\"}");
    }

    private ScenarioBuilder range(boolean warmUp) {
        return booker(
                "aralık",
                warmUp,
                this::nextRange,
                name -> http(name)
                        .post("/api/v1/resources/#{roomId}/holds")
                        .header("Authorization", "Bearer #{token}")
                        .body(StringBody("{\"from\":\"#{from}\",\"to\":\"#{to}\"}"))
                        .asJson()
                        .check(status().is(201), jmesPath("id").saveAs("holdId")),
                "{\"kind\":\"RANGE\",\"holdId\":\"#{holdId}\",\"resourceId\":\"#{roomId}\"}");
    }

    private final ScenarioBuilder refresher = scenario("yenileyici")
            .exec(token("ayse"), token("john"))
            .exec(session -> {
                stage.updateAndGet(current -> current == null
                        ? null
                        : new Stage(
                                current.slotEventId(),
                                current.quantityEventId(),
                                current.roomIds(),
                                saved(session, "ayse"),
                                saved(session, "john")));
                return session;
            });

    {
        int total = warmUpSeconds + rampSeconds + seconds;
        List<Function<Boolean, ScenarioBuilder>> kinds = List.of(this::slot, this::quantity, this::range);
        List<PopulationBuilder> children = new ArrayList<>();
        for (Function<Boolean, ScenarioBuilder> kind : kinds) {
            PopulationBuilder measured = kind.apply(false)
                    .injectOpen(
                            rampUsersPerSec(1).to(rate).during(rampSeconds),
                            constantUsersPerSec(rate).during(seconds));
            // Isınmanın son kullanıcısı bitince ölçüm başlar (andThen).
            children.add(
                    warmUpSeconds > 0
                            ? kind.apply(true)
                                    .injectOpen(constantUsersPerSec(1).during(warmUpSeconds))
                                    .andThen(measured)
                            : measured);
        }
        children.add(refresher.injectOpen(
                constantUsersPerSec(1.0 / TOKEN_REFRESH_SECONDS).during(total)));
        List<Assertion> assertions = new ArrayList<>();
        assertions.add(global().failedRequests().count().lte(maxFailed));
        for (String kind : List.of("slot", "adet", "aralık")) {
            assertions.add(
                    details(kind + ": " + HOLD).responseTime().percentile(95.0).lt(p95Millis));
            assertions.add(
                    details(kind + ": " + BOOK).responseTime().percentile(95.0).lt(p95Millis));
            assertions.add(details(kind + ": " + SETTLED, kind + ": " + PAY)
                    .responseTime()
                    .percentile(95.0)
                    .lt(p95Millis));
            assertions.add(details(kind + ": " + SETTLED, kind + ": " + POLL)
                    .responseTime()
                    .percentile(95.0)
                    .lt(p95Millis));
            // Grubun eşiği isteklerin toplamına: ödeme ve sorgular, aradaki beklemeler sayılmaz (ADR-0091'de ölçüldü).
            assertions.add(details(kind + ": " + SETTLED)
                    .responseTime()
                    .percentile(95.0)
                    .lt(settleP95Millis));
        }
        setUp(setup.injectOpen(atOnceUsers(1)).andThen(children))
                .protocols(protocol)
                .assertions(assertions);
    }

    /**
     * Bir türün rezervasyon yapanı: birimi seç, tut, rezervasyon, öde ve onayı bekle. Isınmada adlar {@value #WARM_UP}
     * ile başlar, istekler sessizdir ve ödeme grubu açılmaz: istatistiğe, dolayısıyla eşiklere girmez.
     */
    private ScenarioBuilder booker(
            String kind,
            boolean warmUp,
            Function<Session, Session> pick,
            Function<String, HttpRequestActionBuilder> hold,
            String bookingBody) {
        String label = warmUp ? WARM_UP + kind : kind;
        UnaryOperator<HttpRequestActionBuilder> quiet = request -> warmUp ? request.silent() : request;
        ChainBuilder settle = settle(label, quiet);
        return scenario(label)
                .exec(this::enterStage)
                .exitHereIfFailed()
                .exec(pick)
                .exitHereIfFailed()
                .exec(quiet.apply(hold.apply(label + ": " + HOLD)))
                .exitHereIfFailed()
                .exec(quiet.apply(http(label + ": " + BOOK)
                        .post("/api/v1/bookings")
                        .header("Authorization", "Bearer #{token}")
                        .body(StringBody(bookingBody))
                        .asJson()
                        .check(status().is(201), jmesPath("id").saveAs("bookingId"))))
                .exitHereIfFailed()
                .exec(session -> session.set("idempotencyKey", UUID.randomUUID().toString()))
                .exec(warmUp ? settle : group(label + ": " + SETTLED).on(settle));
    }

    /** Öde ve onayı bekle: ödeme (202), sonra {@code PAYING} sürdükçe sorgu; onay {@code CONFIRMED}. */
    private ChainBuilder settle(String label, UnaryOperator<HttpRequestActionBuilder> quiet) {
        return exec(quiet.apply(http(label + ": " + PAY)
                        .post("/api/v1/bookings/#{bookingId}/payment")
                        .header("Authorization", "Bearer #{token}")
                        .header("Idempotency-Key", "#{idempotencyKey}")
                        .body(StringBody("{\"paymentMethod\":\"card\"}"))
                        .asJson()
                        .check(status().is(202), jmesPath("status").saveAs("bookingStatus"))))
                .exitHereIfFailed()
                .asLongAs(session -> "PAYING".equals(session.getString("bookingStatus")), "poll")
                .on(exec(session -> session.getInt("poll") >= maxPolls ? session.markAsFailed() : session)
                        .exitHereIfFailed()
                        .pause(pollEvery)
                        .exec(quiet.apply(http(label + ": " + POLL)
                                .get("/api/v1/bookings/#{bookingId}")
                                .header("Authorization", "Bearer #{token}")
                                .check(status().is(200), jmesPath("status").saveAs("bookingStatus")))))
                .exec(session ->
                        "CONFIRMED".equals(session.getString("bookingStatus")) ? session : session.markAsFailed());
    }

    /** Sıradaki aralık: kullanıcı {@code n} odaya {@code n % ROOMS}, saate {@code n / ROOMS}. */
    private Session nextRange(Session session) {
        var current = Objects.requireNonNull(stage.get());
        int n = rangeUsers.getAndIncrement();
        Instant from = rangeStart.plus(n / ROOMS, ChronoUnit.HOURS);
        return session.set("roomId", current.roomIds().get(n % ROOMS))
                .set("from", from.toString())
                .set("to", from.plus(1, ChronoUnit.HOURS).toString());
    }

    private Session enterStage(Session session) {
        var current = stage.get();
        if (current == null) {
            return session.markAsFailed();
        }
        return session.set("slotEventId", current.slotEventId())
                .set("quantityEventId", current.quantityEventId())
                .set("token", session.userId() % 2 == 0 ? current.ayseToken() : current.johnToken());
    }

    private static String stageBody() {
        String rows = String.join(
                ",",
                IntStream.rangeClosed(1, ROWS)
                        .mapToObj(row -> "{\"label\":\"" + row + "\",\"slots\":" + SLOTS_PER_ROW + "}")
                        .toList());
        return "{\"name\":\"Yük Sahnesi\",\"sections\":[{\"code\":\"A\",\"rows\":[" + rows + "]}]}";
    }

    private static ChainBuilder event(String name, String resourceKey, String section, int amount, String saveAs) {
        return exec(http(name)
                        .post("/api/v1/events")
                        .header("Authorization", "Bearer #{orhan}")
                        .body(StringBody(session -> """
                                {"name":"Yük","resourceId":"%s","startsAt":"%s","endsAt":"%s",\
                                "prices":[{"section":"%s","amount":%s,"currency":"TRY"}]}""".formatted(
                                        saved(session, resourceKey),
                                        aMonthFromNow(0),
                                        aMonthFromNow(2),
                                        section,
                                        String.valueOf(amount))))
                        .asJson()
                        .check(status().is(201), jmesPath("id").saveAs(saveAs)))
                .exec(http(name + ": yayınla")
                        .post("/api/v1/events/#{" + saveAs + "}/publish")
                        .header("Authorization", "Bearer #{orhan}")
                        .check(status().is(200)));
    }

    private static List<String> append(List<String> list, String value) {
        List<String> copy = new ArrayList<>(list);
        copy.add(value);
        return List.copyOf(copy);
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
