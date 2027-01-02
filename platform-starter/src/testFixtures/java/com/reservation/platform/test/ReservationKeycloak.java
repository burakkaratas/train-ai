package com.reservation.platform.test;

import com.fasterxml.jackson.annotation.JsonProperty;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Testler için gerçek bir Keycloak (Testcontainers). Docker Compose'un kullandığı realm dosyasının aynısını içe aktarır
 * ({@code infra/keycloak/reservation-realm.json}): testteki kullanıcılar, roller ve client'lar yereldekiyle birebir aynıdır.
 *
 * <p>Container JVM başına bir kez ve ilk kullanımda başlar (holder idiom); aynı test çalıştırmasındaki tüm test sınıfları
 * onu paylaşır. Testler bitince Testcontainers'ın Ryuk container'ı onu siler.
 *
 * <pre>{@code
 * @DynamicPropertySource
 * static void keycloak(DynamicPropertyRegistry registry) {
 *     ReservationKeycloak.registerIssuer(registry);
 * }
 * ...
 * String token = ReservationKeycloak.accessToken("ayse");
 * }</pre>
 */
public final class ReservationKeycloak {

    /** infra/compose.yaml'daki imajla aynı tutulmalı: test ile yerel ortam aynı Keycloak sürümünü kullanır. */
    public static final String IMAGE = "quay.io/keycloak/keycloak:26.8.2";

    public static final String REALM = "reservation";

    /** Realm dosyasındaki tüm test kullanıcılarının parolası. */
    private static final String PASSWORD = "test";

    /** Password grant'e izin veren tek client; yalnızca yerel geliştirme ve test içindir (ADR-0012). */
    private static final String DEV_CLIENT = "reservation-dev-cli";

    /** Servisin istemci kaydının gizli anahtarı (ADR-0041). */
    private static final String CLIENT_SECRET =
            "spring.security.oauth2.client.registration.reservation-service.client-secret";

    private ReservationKeycloak() {}

    private static final class Holder {
        private static final KeycloakContainer CONTAINER = start();

        private static KeycloakContainer start() {
            // try-with-resources değil: container test JVM'i boyunca açık kalmalı, Ryuk kapatır.
            @SuppressWarnings("resource")
            KeycloakContainer container =
                    new KeycloakContainer(IMAGE).withRealmImportFile("/keycloak/reservation-realm.json");
            container.start();
            return container;
        }
    }

    /**
     * Token'daki {@code iss} değeri. Container'da KC_HOSTNAME yoktur; Keycloak issuer'ı isteğin geldiği adresten üretir.
     * Token alan test ile token doğrulayan uygulama Keycloak'a aynı adresten gittiği için değer tutarlıdır.
     */
    public static String issuerUri() {
        String base = Holder.CONTAINER.getAuthServerUrl();
        return (base.endsWith("/") ? base : base + "/") + "realms/" + REALM;
    }

    /**
     * Uygulamanın token'ları bu Keycloak'a göre doğrulamasını sağlar (varsayılan localhost:8180'in yerine). Servisin
     * kendi token'ı için gizli anahtarı da verir: realm'de istemcinin adı. Gizli anahtar yalnızca {@code dev}'de
     * varsayılanlıdır (ADR-0045); testler profil kullanmaz, anahtar ortamdan geliyormuş gibi buradan gelir.
     */
    public static void registerIssuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", ReservationKeycloak::issuerUri);
        registry.add(CLIENT_SECRET, () -> "${spring.application.name}");
    }

    /** Keycloak'ın Admin API'sini çağıran servis için ({@code spring.http.serviceclient.keycloak}, ADR-0108). */
    public static void registerAdminApi(DynamicPropertyRegistry registry) {
        registerIssuer(registry);
        registry.add(
                "spring.http.serviceclient.keycloak.base-url",
                () -> issuerUri().replace("/realms/" + REALM, "/admin/realms/" + REALM));
    }

    /** Realm'deki bir kullanıcı için access token (password grant). Kullanıcılar: ayse, john, orhan, zeynep, ada. */
    public static String accessToken(String username) {
        return accessToken(username, PASSWORD);
    }

    /** Testin kendi açtığı kullanıcı için: realm'in parola kuralı sabit test parolasını kabul etmez (ADR-0102). */
    public static String accessToken(String username, String password) {
        return passwordGrant(issuerUri(), DEV_CLIENT, username, password);
    }

    /**
     * Keycloak'ın kendi yönetim realm'inden (master) alınan token. İmzası geçerlidir ama başka bir issuer'a ve başka
     * anahtarlara aittir: "geçerli ama bizim değil" senaryosunu test etmek için.
     */
    public static String masterAdminToken() {
        String base = Holder.CONTAINER.getAuthServerUrl();
        String masterIssuer = (base.endsWith("/") ? base : base + "/") + "realms/master";
        return passwordGrant(
                masterIssuer, "admin-cli", Holder.CONTAINER.getAdminUsername(), Holder.CONTAINER.getAdminPassword());
    }

    /**
     * Bir servisin kendi token'ı (client credentials, ADR-0041). İstemciler servislerin adıyla: {@code inventory-service},
     * {@code booking-service}, ...; gizli anahtar yerelde istemcinin adı.
     */
    public static String serviceToken(String clientId) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientId);
        return token(issuerUri(), form, clientId);
    }

    /**
     * Token'daki {@code sub}: kullanıcının Keycloak'taki kimliği. Realm dosyasında sabit değil, container her açılışta
     * yeniden üretir; testler onu token'dan okur (ör. bir servisin "bu müşteri adına" dediği kimlik, ADR-0042). İmza
     * denetlenmez: token testin kendi aldığı token'dır.
     */
    public static UUID subject(String token) {
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("JWT değil");
        }
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        return UUID.fromString(
                JsonMapper.builder().build().readTree(payload).path("sub").asString());
    }

    private static String passwordGrant(String issuer, String clientId, String username, String password) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "password");
        form.add("client_id", clientId);
        form.add("username", username);
        form.add("password", password);
        return token(issuer, form, username);
    }

    private static String token(String issuer, LinkedMultiValueMap<String, String> form, String who) {
        TokenResponse response = RestClient.create()
                .post()
                .uri(issuer + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(TokenResponse.class);
        if (response == null) {
            throw new IllegalStateException("Keycloak token yanıtı boş: " + who);
        }
        return response.accessToken();
    }

    /** Token yanıtından sadece ihtiyacımız olan alan. */
    record TokenResponse(@JsonProperty("access_token") String accessToken) {}
}
