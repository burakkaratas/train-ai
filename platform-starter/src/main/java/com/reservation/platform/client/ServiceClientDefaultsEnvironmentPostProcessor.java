package com.reservation.platform.client;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Servisler arası çağrının varsayılanları (ADR-0041). Beş serviste aynı; servisin {@code application.yaml} dosyası ya
 * da ortam değişkeni her zaman üstün gelir ({@code addLast}).
 *
 * <ul>
 *   <li><b>Kimlik:</b> istemcinin adı {@code spring.application.name}; Keycloak'ta aynı adla bir gizli istemci var.
 *       Gizli anahtar yerelde istemcinin adıdır (veritabanı ve Redis parolaları gibi); üretimde
 *       {@code SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_RESERVATION_SERVICE_CLIENT_SECRET} ortamdan gelir.
 *   <li><b>Token adresi</b> token doğrulamanın issuer'ından türetilir: issuer değişince (testte Testcontainers) ikisi
 *       birlikte değişir. {@code issuer-uri} verilseydi Spring açılışta Keycloak'a giderdi; Keycloak kapalıyken servis
 *       açılmazdı (ADR-0013: servis Keycloak'tan bağımsız açılır).
 *   <li><b>Zaman aşımı:</b> bağlantı 1 saniye, okuma 2 saniye. Yanıt vermeyen bir servis çağıranı da tutmasın;
 *       Tomcat'in thread'i (sanal da olsa) ve istemcinin bekleyişi sınırlı. Grup başına
 *       {@code spring.http.serviceclient.<grup>.read-timeout} ile değişir.
 * </ul>
 */
public final class ServiceClientDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationServiceClientDefaults";

    private static final String REGISTRATION =
            "spring.security.oauth2.client.registration." + ServiceClients.REGISTRATION_ID + ".";

    static final Map<String, Object> DEFAULTS = Map.of(
            REGISTRATION + "client-id",
            "${spring.application.name}",
            REGISTRATION + "client-secret",
            "${spring.application.name}",
            REGISTRATION + "authorization-grant-type",
            "client_credentials",
            REGISTRATION + "provider",
            "reservation",
            "spring.security.oauth2.client.provider.reservation.token-uri",
            "${spring.security.oauth2.resourceserver.jwt.issuer-uri}/protocol/openid-connect/token",
            "spring.http.clients.connect-timeout",
            "1s",
            "spring.http.clients.read-timeout",
            "2s");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, DEFAULTS));
    }
}
