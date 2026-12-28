package com.reservation.webbff;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.ReservationLogin;
import com.reservation.platform.test.BrowserSession;
import com.reservation.platform.test.ReservationKeycloak;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tarayıcı uygulamasının kimlik yolu (ADR-0095, ADR-0096), gerçek Keycloak ve gerçek Redis ile; api-gateway'in yerinde
 * kaydeden bir sunucu. İstemci realm dosyasındaki {@code reservation-web-bff}; geri dönüş adresi oradaki compose adresi.
 *
 * <ul>
 *   <li>Girişsiz sayfa Keycloak'a (PKCE), girişsiz {@code /api} 401 ProblemDetail (yönlendirme yok).
 *   <li>Giriş sonrası {@code /api/me} ad, roller ve dil; {@code /api/v1/**} kullanıcının token'ıyla gateway'e.
 *   <li>Token tarayıcıya inmez: çerezler yalnızca {@code SESSION} ({@code HttpOnly}, {@code SameSite=Lax}) ve okunabilir
 *       {@code XSRF-TOKEN}; hiçbiri JWT taşımaz.
 *   <li>CSRF: başlıksız POST 403 ve gateway'e gitmez; {@code X-XSRF-TOKEN} ile gider.
 *   <li>Oturum Redis'te: anahtar {@code web_bff:session:sessions:*}; Redis'ten silinince kullanıcı girişsiz.
 *   <li>Çıkış Keycloak'ta da (RP-initiated logout).
 * </ul>
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.security.oauth2.client.registration.reservation-user.client-secret=reservation-web-bff",
            "spring.security.oauth2.client.registration.reservation-user.redirect-uri="
                    + LoginAndRelayIT.REGISTERED_REDIRECT,
            "spring.http.clients.imperative.factory=jdk"
        })
class LoginAndRelayIT {

    /** Keycloak'taki {@code reservation-web-bff} istemcisinin compose'daki adresi (realm dosyası). */
    static final String REGISTERED_APP = "http://localhost:8088";

    static final String REGISTERED_REDIRECT = REGISTERED_APP + "/login/oauth2/code/" + ReservationLogin.REGISTRATION_ID;

    static final RecordingGateway GATEWAY = RecordingGateway.start();

    @DynamicPropertySource
    static void keycloakAndGateway(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("services.api-gateway.url", GATEWAY::url);
    }

    @AfterAll
    static void stopGateway() {
        GATEWAY.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void clear() {
        GATEWAY.clear();
    }

    @Test
    void anonymousPageIsSentToKeycloakWithPkce() {
        var browser = browser();

        assertThat(BrowserSession.location(browser.get("/"))).endsWith(ReservationLogin.LOGIN_PAGE);
        assertThat(BrowserSession.location(browser.get("/provider/reports"))).endsWith(ReservationLogin.LOGIN_PAGE);
        String authorize = BrowserSession.location(browser.get(ReservationLogin.LOGIN_PAGE));
        assertThat(authorize)
                .startsWith(ReservationKeycloak.issuerUri() + "/protocol/openid-connect/auth")
                .contains("client_id=reservation-web-bff")
                .contains("code_challenge_method=S256");
    }

    @Test
    void anonymousApiGets401ProblemWithoutRedirect() {
        var response = browser().get("/api/me");

        assertThat(response.statusCode())
                .as("yanıt başlıkları: %s", response.headers().map())
                .isEqualTo(401);
        assertThat(response.headers().firstValue("Location")).isEmpty();
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("\"status\":401");
        assertThat(GATEWAY.received()).isEmpty();
    }

    @Test
    void loginGivesNameRolesAndLocaleAndRelaysTheUsersToken() {
        var browser = browser().login("orhan");

        var me = browser.get("/api/me");
        assertThat(me.statusCode()).isEqualTo(200);
        JsonNode body = json(me.body());
        assertThat(body.path("name").asString()).isEqualTo("Orhan Demir");
        assertThat(body.path("roles").valueStream().map(JsonNode::asString)).containsExactly("CUSTOMER", "PROVIDER");
        assertThat(body.path("locale").asString()).isEqualTo("tr");

        var events = browser.get("/api/v1/events?from=2026-12-01", "Accept-Language", "en");
        assertThat(events.statusCode()).isEqualTo(200);
        assertThat(GATEWAY.received()).singleElement().satisfies(received -> {
            assertThat(received.path()).isEqualTo("/api/v1/events");
            assertThat(received.header("Accept-Language")).isEqualTo("en");
            JsonNode token = payload(received.header("Authorization"));
            assertThat(token.path("preferred_username").asString()).isEqualTo("orhan");
            assertThat(token.path("azp").asString()).isEqualTo("reservation-web-bff");
            assertThat(token.path("aud").toString()).contains("reservation-api");
        });
    }

    /** Giriş sonrası kabuk ve ona bağlı karma adlı varlıklar jar'dan verilir (ADR-0096: SPA geri dönüşü dosyaları ezmez). */
    @Test
    void theShellAndItsHashedAssetsAreServedAfterLogin() {
        var browser = browser().login("orhan");

        assertServesShellAndAsset(browser, "/", "/assets/");
        assertServesShellAndAsset(browser, "/provider/reports", "/provider/assets/");
    }

    private static void assertServesShellAndAsset(BrowserSession browser, String page, String assetPrefix) {
        var shell = browser.get(page);
        assertThat(shell.statusCode()).as("%s", page).isEqualTo(200);
        assertThat(shell.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("text/html"));
        Matcher script = Pattern.compile("src=\"(" + Pattern.quote(assetPrefix) + "index-[^\"]+\\.js)\"")
                .matcher(shell.body());
        assertThat(script.find()).as("kabukta betik: %s", shell.body()).isTrue();

        var asset = browser.get(script.group(1));
        assertThat(asset.statusCode())
                .as("%s başlıklar %s gövde %s", script.group(1), asset.headers().map(), asset.body())
                .isEqualTo(200);
        assertThat(asset.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).contains("javascript"));
        assertThat(asset.headers().firstValue("Cache-Control"))
                .hasValueSatisfying(cache -> assertThat(cache).contains("immutable"));
        assertThat(shell.headers().firstValue("Cache-Control"))
                .as("kabuk her açılışta sorulur: yeni sürüm hemen görünür")
                .hasValueSatisfying(cache -> assertThat(cache).contains("no-cache"));
        assertThat(browser.get(script.group(1), "Accept-Encoding", "gzip")
                        .headers()
                        .firstValue("Content-Encoding"))
                .as("betik sıkıştırılmış gider (ADR-0100)")
                .contains("gzip");
    }

    /** Tarayıcı her isteğinde gzip ister; iptalin If-Match'i (ADR-0074) güçlü ETag'i bozulmadan bulmalı (ADR-0100). */
    @Test
    void strongEtagsPassThroughUntouchedWhenTheBrowserAsksForGzip() {
        var response = browser().login("ayse").get("/api/v1/bookings", "Accept-Encoding", "gzip");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(response.headers().firstValue("ETag")).contains(RecordingGateway.ETAG);
    }

    /** Tarayıcının ölçümleri (ADR-0100): oturum ve CSRF ister, gateway'e gitmez, sınır dışı gövde 400. */
    @Test
    void telemetryNeedsTheSessionAndTheCsrfHeaderAndIsValidated() {
        String body = """
                {"app": "CUSTOMER", "vitals": [{"name": "LCP", "value": 1240.5}],
                 "errors": [{"type": "TypeError", "message": "x", "page": "/bookings/$bookingId"}]}""";
        var browser = browser().login("ayse");
        browser.get("/");
        String csrf = browser.cookie("XSRF-TOKEN").orElseThrow();

        assertThat(browser.post("/api/telemetry", body, "Content-Type", "application/json")
                        .statusCode())
                .isEqualTo(403);
        assertThat(telemetry(browser, csrf, body)).isEqualTo(204);
        assertThat(telemetry(browser, csrf, body.replace("LCP", "FID"))).isEqualTo(400);
        assertThat(telemetry(browser, csrf, body.replace("1240.5", "-1"))).isEqualTo(400);
        assertThat(telemetry(browser, csrf, body.replace("$bookingId", "42?q=1")))
                .as("rota kalıbı beklenir, adres değil")
                .isEqualTo(400);
        assertThat(GATEWAY.received()).isEmpty();
    }

    private static int telemetry(BrowserSession browser, String csrf, String body) {
        return browser.post("/api/telemetry", body, "Content-Type", "application/json", "X-XSRF-TOKEN", csrf)
                .statusCode();
    }

    @Test
    void theBrowserSeesOnlyTheSessionAndCsrfCookiesAndNoToken() {
        var browser = browser();
        browser.login("ayse");
        var page = browser.get("/");

        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(browser.appCookies().keySet()).containsExactlyInAnyOrder("SESSION", "XSRF-TOKEN");
        assertThat(browser.appCookies().values())
                .noneSatisfy(value -> assertThat(value).startsWith("eyJ"));
        List<String> setCookies = browser.appSetCookieHeaders();
        assertThat(setCookies)
                .anySatisfy(cookie -> assertThat(cookie.toLowerCase(Locale.ROOT))
                        .startsWith("session=")
                        .contains("httponly")
                        .contains("samesite=lax"))
                .anySatisfy(cookie -> assertThat(cookie.toLowerCase(Locale.ROOT))
                        .startsWith("xsrf-token=")
                        .doesNotContain("httponly"));
    }

    @Test
    void postWithoutCsrfHeaderIsForbiddenAndNeverReachesTheGateway() {
        var browser = browser().login("ayse");

        var without = browser.post("/api/v1/bookings", "{}", "Content-Type", "application/json");
        assertThat(without.statusCode()).isEqualTo(403);
        assertThat(GATEWAY.received()).isEmpty();

        var with = browser.post(
                "/api/v1/bookings",
                "{}",
                "Content-Type",
                "application/json",
                "X-XSRF-TOKEN",
                browser.cookie("XSRF-TOKEN").orElseThrow());
        assertThat(with.statusCode()).isEqualTo(200);
        assertThat(GATEWAY.received()).singleElement().satisfies(received -> {
            assertThat(received.method()).isEqualTo("POST");
            assertThat(received.header("Authorization")).startsWith("Bearer ");
            assertThat(received.header("Cookie"))
                    .as("oturum çerezi gateway'e gitmez")
                    .isNull();
        });
    }

    @Test
    void sessionLivesInRedisAndDeletingItLogsTheUserOut() {
        var browser = browser().login("ayse");
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(200);

        List<String> keys = sessionKeys();
        assertThat(keys).isNotEmpty().allSatisfy(key -> assertThat(key).startsWith("web_bff:session:sessions:"));
        redis.delete(keys);

        assertThat(browser.get("/api/me").statusCode()).isEqualTo(401);
    }

    @Test
    void logoutNeedsCsrfAndEndsTheKeycloakSessionToo() {
        var browser = browser().login("ayse");

        assertThat(browser.post("/logout", "", "Content-Type", "application/x-www-form-urlencoded")
                        .statusCode())
                .isEqualTo(403);

        String target = BrowserSession.location(browser.post(
                "/logout",
                "_csrf=" + browser.cookie("XSRF-TOKEN").orElseThrow(),
                "Content-Type",
                "application/x-www-form-urlencoded"));
        assertThat(target)
                .startsWith(ReservationKeycloak.issuerUri() + "/protocol/openid-connect/logout")
                .contains("client_id=reservation-web-bff")
                .contains("post_logout_redirect_uri=http://localhost:" + port + "/")
                .contains("id_token_hint=");
        assertThat(browser.get("/api/me").statusCode()).isEqualTo(401);
    }

    private List<String> sessionKeys() {
        return redis.execute((RedisConnection connection) -> {
            try (Cursor<byte[]> cursor = connection
                    .keyCommands()
                    .scan(ScanOptions.scanOptions()
                            .match("web_bff:session:sessions:*")
                            .count(100)
                            .build())) {
                return cursor.stream()
                        .map(key -> new String(key, StandardCharsets.UTF_8))
                        .toList();
            }
        });
    }

    private BrowserSession browser() {
        return BrowserSession.of("http://localhost:" + port, REGISTERED_APP);
    }

    private static JsonNode json(String body) {
        return JsonMapper.builder().build().readTree(body);
    }

    private static JsonNode payload(@Nullable String authorization) {
        assertThat(authorization).isNotNull().startsWith("Bearer ");
        assert authorization != null;
        String jwt = authorization.substring("Bearer ".length());
        return json(new String(Base64.getUrlDecoder().decode(jwt.split("\\.", -1)[1]), StandardCharsets.UTF_8));
    }
}
