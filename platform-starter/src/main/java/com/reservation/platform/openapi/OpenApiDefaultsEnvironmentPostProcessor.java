package com.reservation.platform.openapi;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * springdoc ayarlarının varsayılanları (ADR-0015). Güvenlik varsayılanları gibi
 * ({@code SecurityDefaultsEnvironmentPostProcessor}) springdoc'un kendi anahtarlarıdır ve <b>en düşük önceliğe</b>
 * eklenir: servis, ortam değişkeni veya komut satırı her zaman üstün gelir.
 *
 * <ul>
 *   <li>{@code oauth.client-id}: Swagger UI tarayıcıda çalışır, bu yüzden gizli anahtarı olmayan public istemci
 *       {@code reservation-web} kullanılır (ADR-0012). Gizli anahtar ({@code client-secret}) asla yazılmaz.
 *   <li>{@code use-pkce-with-authorization-code-grant}: springdoc'ta varsayılanı {@code false}. Açılmazsa Keycloak
 *       isteği reddeder: {@code reservation-web} PKCE (S256) ister. RFC 9700 §2.1.1: public istemci PKCE kullanmak
 *       ZORUNDADIR.
 *   <li>{@code oauth.scopes}: {@code openid} seçili gelir; Keycloak OpenID Connect girişi yapar.
 *   <li>{@code writer-with-order-by-keys}: alanlar alfabetik sırayla yazılır. Aynı kod her seferinde birebir aynı
 *       belgeyi üretir; belgeler arasındaki fark yalnızca gerçek API değişikliğini gösterir.
 *   <li>{@code java-nullable-property-customizer}: {@code @Nullable} alan belgede {@code "null"} tipini de alır;
 *       springdoc'ta varsayılanı kapalı. Zorunlu alanlar {@link RecordContractModelConverter}'dan gelir.
 *   <li>{@code default-produces-media-type}: springdoc'un varsayılanı {@code *}{@code /*}; API'miz yalnızca JSON
 *       döner.
 * </ul>
 */
public final class OpenApiDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationOpenApiDefaults";

    static final Map<String, Object> DEFAULTS = Map.of(
            "springdoc.swagger-ui.oauth.client-id", "reservation-web",
            "springdoc.swagger-ui.oauth.use-pkce-with-authorization-code-grant", "true",
            "springdoc.swagger-ui.oauth.scopes", "openid",
            "springdoc.writer-with-order-by-keys", "true",
            "springdoc.default-produces-media-type", "application/json",
            "springdoc.model-converters.java-nullable-property-customizer.enabled", "true");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, DEFAULTS));
    }
}
