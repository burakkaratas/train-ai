package com.reservation.platform.registration;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.BrowserSession;
import com.reservation.platform.test.ReservationKeycloak;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kayıt akışı (ADR-0102), compose'un realm dosyasıyla: kullanıcı formu doldurur, e-postadaki bağlantıyla adresini
 * doğrular, şifresini belirler ve {@code CUSTOMER} olur. Realm'in dört ayarını (kayıt, doğrulama, varsayılan rol, şifre
 * politikası) birlikte denetler; biri eksik kalırsa kayıt çalışıyor görünür ama kullanıcı ya doğrulanmamış ya rolsüzdür.
 */
class SelfRegistrationIT {

    private static final String PASSWORD = "uzun-bir-sifre-1";
    private static final String REDIRECT = "http://127.0.0.1:9999/callback";
    private static final Pattern FORM_ACTION = Pattern.compile("action=\"([^\"]*+)\"");
    private static final Pattern LINK = Pattern.compile("https?://\\S+");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Network NETWORK = Network.newNetwork();

    /** Realm dosyasındaki SMTP adresi {@code mailpit:1025}; imaj infra/compose.yaml'dakiyle aynı. */
    private static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35.1")
            .withNetwork(NETWORK)
            .withNetworkAliases("mailpit")
            .withExposedPorts(8025)
            .waitingFor(Wait.forHttp("/readyz").forPort(8025));

    private static final KeycloakContainer KEYCLOAK = new KeycloakContainer(ReservationKeycloak.IMAGE)
            .withNetwork(NETWORK)
            .withRealmImportFile("/keycloak/reservation-realm.json");

    @BeforeAll
    static void start() {
        MAILPIT.start();
        KEYCLOAK.start();
    }

    @AfterAll
    static void stop() {
        KEYCLOAK.stop();
        MAILPIT.stop();
        NETWORK.close();
    }

    @Test
    void aRegisteredUserVerifiesTheEmailSetsAPasswordAndBecomesACustomer() {
        String email = "deniz@example.test";
        BrowserSession browser = BrowserSession.of(realm(), realm());

        HttpResponse<String> form = browser.get("/protocol/openid-connect/registrations?client_id=reservation-web"
                + "&response_type=code&scope=openid&redirect_uri=" + encode(REDIRECT)
                + "&code_challenge_method=S256&code_challenge=" + "a".repeat(43));
        HttpResponse<String> refused =
                submit(browser, form, Map.of("email", email, "firstName", "Deniz", "lastName", "Er"));
        assertThat(refused.body())
                .as("koşullar kabul edilmeden hesap açılmaz (ADR-0108)")
                .contains("input-error-terms-accepted");
        HttpResponse<String> waiting = submit(
                browser,
                refused,
                Map.of("email", email, "firstName", "Deniz", "lastName", "Er", "termsAccepted", "on"));
        assertThat(waiting.body()).doesNotContain("input-error-terms-accepted");
        assertThat(waiting.statusCode())
                .as("uygulamaya dönmez, doğrulama bekler")
                .isEqualTo(200);
        assertThat(token(browser, email).statusCode())
                .as("doğrulanmadan token yok")
                .isEqualTo(400);

        HttpResponse<String> passwordForm = follow(browser, browser.get(linkMailedTo(email)));
        HttpResponse<String> rejected = submit(browser, passwordForm, passwords("kisa"));
        assertThat(rejected.statusCode()).as("politikadan kısa şifre").isEqualTo(200);
        HttpResponse<String> done = submit(browser, rejected, passwords(PASSWORD));
        assertThat(BrowserSession.location(done)).startsWith(REDIRECT).contains("code=");

        JsonNode claims = claims(token(browser, email));
        assertThat(claims.path("email_verified").asBoolean()).isTrue();
        assertThat(claims.path("realm_access").path("roles").valueStream().map(JsonNode::asString))
                .contains("CUSTOMER")
                .doesNotContain("PROVIDER", "ADMIN", "SERVICE");

        // Kutunun zorunlu olması yetmez: Keycloak kabul anını yalnızca TERMS_AND_CONDITIONS eylemi açıkken yazar.
        String accepted = user(browser, claims.path("sub").asString())
                .path("attributes")
                .path("terms_and_conditions")
                .path(0)
                .asString("");
        assertThat(accepted).as("koşulların kabul anı (ADR-0108)").isNotEmpty();
        assertThat(Instant.ofEpochSecond(Long.parseLong(accepted)))
                .isBetween(Instant.now().minusSeconds(300), Instant.now().plusSeconds(60));
    }

    private static Map<String, String> passwords(String password) {
        return Map.of("password-new", password, "password-confirm", password);
    }

    private static HttpResponse<String> submit(
            BrowserSession browser, HttpResponse<String> page, Map<String, String> fields) {
        String target = FORM_ACTION
                .matcher(page.body())
                .results()
                .map(form -> form.group(1).replace("&amp;", "&"))
                .filter(action -> action.contains("login-actions"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("form yok: " + page.statusCode() + " " + page.uri()));
        return follow(browser, browser.post(target, body(fields), "Content-Type", "application/x-www-form-urlencoded"));
    }

    /** Keycloak'ın kendi içindeki yönlendirmeleri izler; uygulamaya dönen yönlendirmede durur. */
    private static HttpResponse<String> follow(BrowserSession browser, HttpResponse<String> response) {
        HttpResponse<String> current = response;
        while (current.statusCode() / 100 == 3
                && !BrowserSession.location(current).startsWith(REDIRECT)) {
            current = browser.get(BrowserSession.location(current));
        }
        return current;
    }

    private static HttpResponse<String> token(BrowserSession browser, String email) {
        return browser.post(
                "/protocol/openid-connect/token",
                body(Map.of(
                        "grant_type",
                        "password",
                        "client_id",
                        "reservation-dev-cli",
                        "username",
                        email,
                        "password",
                        PASSWORD)),
                "Content-Type",
                "application/x-www-form-urlencoded");
    }

    /** Kullanıcı, membership-service'in okuduğu yoldan: Admin API, servis hesabı ve {@code kc-admin-api} kapsamı. */
    private static JsonNode user(BrowserSession browser, String id) {
        HttpResponse<String> token = browser.post(
                "/protocol/openid-connect/token",
                body(Map.of(
                        "grant_type",
                        "client_credentials",
                        "client_id",
                        "membership-service",
                        "client_secret",
                        "membership-service",
                        "scope",
                        "kc-admin-api")),
                "Content-Type",
                "application/x-www-form-urlencoded");
        String bearer = JSON.readTree(token.body()).path("access_token").asString();
        HttpResponse<String> found = browser.get(
                realm().replace("/realms/", "/admin/realms/") + "/users/" + id, "Authorization", "Bearer " + bearer);
        assertThat(found.statusCode()).as(found.body()).isEqualTo(200);
        return JSON.readTree(found.body());
    }

    private static JsonNode claims(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String accessToken = JSON.readTree(response.body()).path("access_token").asString();
        String payload = accessToken.split("\\.", -1)[1];
        return JSON.readTree(new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8));
    }

    private static String linkMailedTo(String email) {
        BrowserSession mail =
                BrowserSession.of("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025), "http://mailpit");
        String id = Awaitility.await()
                .atMost(Duration.ofSeconds(20))
                .until(
                        () -> JSON.readTree(mail.get("/api/v1/search?query=" + encode("to:" + email))
                                        .body())
                                .path("messages")
                                .path(0)
                                .path("ID")
                                .asString(""),
                        found -> !found.isEmpty());
        String text = JSON.readTree(mail.get("/api/v1/message/" + id).body())
                .path("Text")
                .asString();
        return LINK.matcher(text)
                .results()
                .map(link -> link.group())
                .findFirst()
                .orElseThrow(() -> new AssertionError("e-postada bağlantı yok: " + text));
    }

    private static String realm() {
        String base = KEYCLOAK.getAuthServerUrl();
        return (base.endsWith("/") ? base : base + "/") + "realms/" + ReservationKeycloak.REALM;
    }

    private static String body(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(field -> encode(field.getKey()) + "=" + encode(field.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
