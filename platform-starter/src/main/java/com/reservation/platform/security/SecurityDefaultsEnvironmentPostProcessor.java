package com.reservation.platform.security;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Token doğrulama ayarlarının varsayılanları (ADR-0013). Beş serviste aynı olan değerler beş {@code application.yaml}
 * dosyasına kopyalanmaz, burada bir kez yazılır.
 *
 * <p>Ayarlar Spring Boot'un kendi anahtarlarıdır; yeni bir anahtar icat edilmez. Bu kaynak <b>en düşük önceliğe</b>
 * eklenir ({@code addLast}): servisin {@code application.yaml} dosyası, ortam değişkeni
 * ({@code SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI}) veya komut satırı her zaman üstün gelir.
 *
 * <ul>
 *   <li>{@code issuer-uri}: token'daki {@code iss} bununla birebir aynı olmalı. Spring imza anahtarlarını (JWKS) bu
 *       adresin {@code /.well-known/openid-configuration} belgesinden bulur. Keycloak'a ilk istekte gidilir, açılışta
 *       değil: servis Keycloak kapalıyken de ayağa kalkar.
 *   <li>{@code audiences}: token'daki {@code aud} bu değeri içermeli. Başka bir uygulama için üretilmiş, imzası geçerli
 *       bir token bu API'ye giremez.
 * </ul>
 */
public final class SecurityDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationSecurityDefaults";

    static final Map<String, Object> DEFAULTS = Map.of(
            "spring.security.oauth2.resourceserver.jwt.issuer-uri", "http://localhost:8180/realms/reservation",
            "spring.security.oauth2.resourceserver.jwt.audiences", "reservation-api");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, DEFAULTS));
    }
}
