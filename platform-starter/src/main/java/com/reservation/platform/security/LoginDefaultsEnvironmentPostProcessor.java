package com.reservation.platform.security;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Tarayıcı girişinin ayarları (ADR-0089), yalnızca {@code reservation.security.mode=login} olan uygulamada. Değerler
 * Spring Boot'un kendi anahtarlarıdır, en düşük öncelikte: uygulamanın dosyası ve ortam üstün gelir.
 *
 * <ul>
 *   <li><b>Adresler tek tek, issuer'sız:</b> {@code issuer-uri} verilseydi Spring Boot açılışta Keycloak'ın keşif
 *       belgesini okurdu; uygulama Keycloak kapalıyken açılamazdı (ADR-0013'teki kural). Tarayıcının gittiği adres
 *       ({@code authorization-uri}) dışarıdaki issuer, sunucunun çağırdıkları (token, imza anahtarları) servis ağındaki
 *       adres ({@code reservation.keycloak.internal-uri}). ID token'ın {@code iss}'i ayrıca denetlenir
 *       ({@code ReservationLoginAutoConfiguration}).
 *   <li><b>userinfo çağrılmaz:</b> adı ve rolleri ID ve access token taşır; girişte Keycloak'a bir istek daha gitmez.
 *   <li><b>Kullanıcının adı {@code sub}:</b> log ve denetim kaydındaki kimlikle aynı (ADR-0018).
 *   <li><b>Gizli anahtar:</b> yalnızca dev profilinde istemcinin adı (realm dosyasındaki gibi); üretimde ortamdan
 *       ({@code SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_RESERVATIONUSER_CLIENTSECRET}).
 * </ul>
 */
public final class LoginDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationLoginDefaults";

    private static final String REGISTRATION =
            "spring.security.oauth2.client.registration." + ReservationLogin.REGISTRATION_ID + ".";

    private static final String PROVIDER = "spring.security.oauth2.client.provider.reservation-login.";

    private static final String ISSUER = "${spring.security.oauth2.resourceserver.jwt.issuer-uri}";

    private static final String INTERNAL = SecurityDefaultsEnvironmentPostProcessor.INTERNAL_URI_PLACEHOLDER;

    static final Map<String, Object> DEFAULTS = Map.of(
            REGISTRATION + "authorization-grant-type", "authorization_code",
            REGISTRATION + "scope", "openid",
            // Spring'in şablonu: isteğin adresinden (ileri başlıklarla, ADR-0077) kurulur; Keycloak'ta kayıtlı olmalı.
            REGISTRATION + "redirect-uri", "{baseUrl}/{action}/oauth2/code/{registrationId}",
            REGISTRATION + "provider", "reservation-login",
            PROVIDER + "authorization-uri", ISSUER + "/protocol/openid-connect/auth",
            PROVIDER + "token-uri", INTERNAL + "/protocol/openid-connect/token",
            PROVIDER + "jwk-set-uri", INTERNAL + "/protocol/openid-connect/certs",
            PROVIDER + "user-name-attribute", "sub");

    static final String CLIENT_SECRET = REGISTRATION + "client-secret";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!ReservationLogin.MODE.equals(environment.getProperty(ReservationLogin.MODE_PROPERTY))) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>(DEFAULTS);
        if (ReservationProfiles.isDev(environment)) {
            defaults.put(CLIENT_SECRET, "${" + REGISTRATION + "client-id}");
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
