package com.reservation.platform.test;

import com.reservation.platform.security.ReservationLogin;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Tarayıcı gibi davranan istemci (ADR-0089): çerezleri tutar, yönlendirmeyi kendisi izlemez. Girişi gerçek Keycloak'ın
 * giriş formundan geçer (Authorization Code); token'ı uygulama alır, test yalnızca oturum çerezini görür.
 *
 * <p>Çerezler adıyla, adres ve {@code Secure} ayırt edilmeden tutulur: Keycloak çerezlerini {@code Secure} işaretler,
 * tarayıcılar onları {@code http://localhost}'ta yine gönderir (localhost güvenli bağlam sayılır); JDK'nın
 * {@code CookieManager}'ı göndermez. Uygulamanın ve Keycloak'ın çerez adları çakışmaz.
 *
 * <p>Uygulama testte rastgele bir portta, Keycloak'taki kayıtlı geri dönüş adresi ise sabit
 * ({@code http://localhost:8087/backoffice/...}). Test, uygulamanın {@code redirect-uri}'sini kayıtlı adrese sabitler;
 * Keycloak'ın geri gönderdiği adresi uygulamanın gerçek adresine çevirip çağırır. Token değişimindeki
 * {@code redirect_uri} kayıtlıyla aynı kalır.
 *
 * <pre>{@code
 * var browser = BrowserSession.of("http://localhost:" + port + "/backoffice", BrowserSession.REGISTERED_BACKOFFICE);
 * browser.login("ada");
 * assertThat(browser.get("/").statusCode()).isEqualTo(200);
 * }</pre>
 */
public final class BrowserSession {

    /** Keycloak'taki {@code reservation-backoffice} istemcisinin compose'daki adresi (realm dosyası). */
    public static final String REGISTERED_BACKOFFICE = "http://localhost:8087/backoffice";

    /** Kayıtlı geri dönüş adresi: uygulamanın {@code redirect-uri}'si testte buna sabitlenir. */
    public static final String REGISTERED_REDIRECT =
            REGISTERED_BACKOFFICE + "/login/oauth2/code/" + ReservationLogin.REGISTRATION_ID;

    /** Formun hedefi; giriş formu olduğu yoldan anlaşılır (tek tırnaksız grup: geri izleme yok, Sonar S8786). */
    private static final Pattern FORM_ACTION = Pattern.compile("action=\"([^\"]*)\"");

    private static final String LOGIN_ACTION = "login-actions/authenticate";

    private static final String PASSWORD = "test";

    private final HttpClient http;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private final List<String> setCookies = new ArrayList<>();
    private final Set<String> appCookieNames = new LinkedHashSet<>();
    private final List<String> appSetCookies = new ArrayList<>();
    private final String app;
    private final String registeredApp;

    private BrowserSession(String app, String registeredApp) {
        this.http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.app = app;
        this.registeredApp = registeredApp;
    }

    /** Oturumsuz bir tarayıcı; {@code app} uygulamanın kökü (bağlam yoluyla). */
    public static BrowserSession of(String app, String registeredApp) {
        return new BrowserSession(app, registeredApp);
    }

    /**
     * Keycloak'ın formuyla giriş: giriş adresi Keycloak'a, form uygulamanın geri dönüş adresine yönlendirir; uygulama
     * kodu token'la değiştirir ve oturumu açar. Realm'deki her kullanıcının parolası {@code test}.
     */
    public BrowserSession login(String username) {
        String authorize = location(get(ReservationLogin.LOGIN_PAGE));
        HttpResponse<String> page =
                send(HttpRequest.newBuilder(URI.create(authorize)).GET());
        String action = FORM_ACTION
                .matcher(page.body())
                .results()
                .map(form -> form.group(1))
                .filter(target -> target.contains(LOGIN_ACTION))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Keycloak'ın giriş formu yok: " + page.statusCode() + " " + authorize))
                .replace("&amp;", "&");
        String callback = location(send(HttpRequest.newBuilder(URI.create(action))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(
                        formBody(Map.of("username", username, "password", PASSWORD, "credentialId", ""))))));
        if (!callback.startsWith(registeredApp)) {
            throw new IllegalStateException("Keycloak uygulamaya dönmedi: " + callback);
        }
        HttpResponse<String> done = get(app + callback.substring(registeredApp.length()));
        if (done.statusCode() != 302 || location(done).contains("error")) {
            throw new IllegalStateException("Giriş tamamlanmadı: " + done.statusCode() + " "
                    + done.headers().map());
        }
        return this;
    }

    /** Uygulamaya {@code GET}; yol uygulamanın köküne göre ya da tam adres. Ek başlıklar ad, değer çiftleri halinde. */
    public HttpResponse<String> get(String path, String... headers) {
        return send(withHeaders(HttpRequest.newBuilder(uri(path)).GET(), headers));
    }

    /** Uygulamaya gövdesiz {@code POST} (ör. çıkış). */
    public HttpResponse<String> post(String path) {
        return send(HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.noBody()));
    }

    /** Uygulamaya gövdeli {@code POST}; ek başlıklar ad, değer çiftleri halinde ({@code Content-Type} de buradan). */
    public HttpResponse<String> post(String path, String body, String... headers) {
        return send(withHeaders(
                HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.ofString(body)), headers));
    }

    /** JDK istemcisi boş başlık dizisini kabul etmez ("wrong number, 0, of parameters"); başlık yoksa dokunulmaz. */
    private static HttpRequest.Builder withHeaders(HttpRequest.Builder builder, String... headers) {
        return headers.length == 0 ? builder : builder.headers(headers);
    }

    /** Tarayıcının elindeki çerezin değeri; yoksa boş. */
    public Optional<String> cookie(String name) {
        return Optional.ofNullable(cookies.get(name));
    }

    /** Tarayıcının elindeki çerezlerin adları (silinenler düşmüş). */
    public Set<String> cookieNames() {
        return Set.copyOf(cookies.keySet());
    }

    /** Tarayıcının elindeki çerezlerin değerleri. */
    public Collection<String> cookieValues() {
        return List.copyOf(cookies.values());
    }

    /** Uygulamadan ve Keycloak'tan gelen bütün {@code Set-Cookie} başlıkları, sırasıyla (bayraklar için). */
    public List<String> setCookieHeaders() {
        return List.copyOf(setCookies);
    }

    /**
     * Yalnızca uygulamanın koyduğu ve hâlâ elde olan çerezler (ad, değer). Keycloak'ınkiler ayrı tutulur: ikisi de
     * {@code localhost}'ta, tarayıcı port ayırt etmez; uygulamanın tarayıcıya ne bıraktığı ancak böyle görülür.
     */
    public Map<String, String> appCookies() {
        Map<String, String> result = new LinkedHashMap<>();
        cookies.forEach((name, value) -> {
            if (appCookieNames.contains(name)) {
                result.put(name, value);
            }
        });
        return Map.copyOf(result);
    }

    /** Yalnızca uygulamanın gönderdiği {@code Set-Cookie} başlıkları, sırasıyla (bayraklar için). */
    public List<String> appSetCookieHeaders() {
        return List.copyOf(appSetCookies);
    }

    /** Yönlendirmenin hedefi; yönlendirme değilse hata. */
    public static String location(HttpResponse<?> response) {
        return response.headers()
                .firstValue("Location")
                .orElseThrow(() -> new IllegalStateException(
                        "yönlendirme değil: " + response.statusCode() + " " + response.uri()));
    }

    private URI uri(String path) {
        return URI.create(path.startsWith("http") ? path : app + path);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        if (!cookies.isEmpty()) {
            request.header(
                    "Cookie",
                    cookies.entrySet().stream()
                            .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                            .collect(Collectors.joining("; ")));
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            List<String> set = response.headers().allValues("Set-Cookie");
            set.forEach(this::remember);
            if (response.uri().toString().startsWith(app)) {
                appSetCookies.addAll(set);
                set.forEach(header -> appCookieNames.add(header.substring(0, header.indexOf('='))));
            }
            return response;
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /** {@code ad=değer; Path=...; Max-Age=0}: silinen çerez (boş değer ya da süresi sıfır) unutulur. */
    private void remember(String setCookie) {
        setCookies.add(setCookie);
        String[] parts = setCookie.split(";", -1);
        int equals = parts[0].indexOf('=');
        String name = parts[0].substring(0, equals).strip();
        String value = parts[0].substring(equals + 1).strip();
        boolean expired = value.isEmpty() || setCookie.toLowerCase(Locale.ROOT).contains("max-age=0");
        if (expired) {
            cookies.remove(name);
        } else {
            cookies.put(name, value);
        }
    }

    private static String formBody(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(field -> URLEncoder.encode(field.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
