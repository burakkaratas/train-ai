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
 * <p>Ayarlar Spring Boot'un kendi anahtarlarıdır; tek istisna {@value #INTERNAL_URI}. Bu kaynak <b>en düşük önceliğe</b>
 * eklenir ({@code addLast}): servisin {@code application.yaml} dosyası, ortam değişkeni
 * ({@code SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI}) veya komut satırı her zaman üstün gelir.
 *
 * <ul>
 *   <li>{@code issuer-uri}: token'daki {@code iss} bununla birebir aynı olmalı: dışarıdaki adres, tarayıcının ve
 *       istemcinin gördüğü.
 *   <li>{@value #INTERNAL_URI}: aynı realm'in servislerin ağındaki adresi (compose'da, Kubernetes'te
 *       {@code http://keycloak:8080/realms/reservation}; ADR-0050). Verilmezse issuer'ın kendisi. İmza anahtarları
 *       (JWKS) ve servis token'ı (ServiceClientDefaultsEnvironmentPostProcessor) bu adresten alınır; iki ayrı
 *       ayar tek adresten türer, birbirinden kopamaz. Keycloak'a ilk istekte gidilir, açılışta değil: servis Keycloak
 *       kapalıyken de ayağa kalkar.
 *   <li>{@code audiences}: token'daki {@code aud} bu değeri içermeli. Başka bir uygulama için üretilmiş, imzası geçerli
 *       bir token bu API'ye giremez.
 * </ul>
 */
public final class SecurityDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationSecurityDefaults";

    /** Realm'in servislerin ağındaki adresi; verilmezse issuer. */
    public static final String INTERNAL_URI = "reservation.keycloak.internal-uri";

    /** {@value #INTERNAL_URI}, yoksa issuer: placeholder olarak, öbür varsayılanlar bundan türer. */
    public static final String INTERNAL_URI_PLACEHOLDER =
            "${" + INTERNAL_URI + ":${spring.security.oauth2.resourceserver.jwt.issuer-uri}}";

    static final Map<String, Object> DEFAULTS = Map.of(
            "spring.security.oauth2.resourceserver.jwt.issuer-uri", "http://localhost:8180/realms/reservation",
            "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                    INTERNAL_URI_PLACEHOLDER + "/protocol/openid-connect/certs",
            "spring.security.oauth2.resourceserver.jwt.audiences", "reservation-api");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, DEFAULTS));
    }
}
