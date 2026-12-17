package com.reservation.platform.test;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;

/**
 * Redis kullanan servisin her Spring testini {@link ReservationRedis}'e bağlar (ADR-0029). Servis testleri hiçbir şey
 * yazmaz: {@code META-INF/spring.factories} ile Spring TestContext her test bağlamı için bunu çağırır.
 *
 * <p>Ölçüt servisin kendi ayarı: ortamda {@code reservation.redis.namespace} varsa container başlatılır, adres ve
 * parola en yüksek öncelikle oraya çevrilir; kullanıcı yine platform-starter'ın varsayılanından gelir. Ayar yoksa
 * (gateway, platform-starter'ın kendi testleri) hiçbir şey yapılmaz, container da başlamaz.
 *
 * <p>Redis'e ulaşılamayan servisi sınayan test ({@link AbstractStartsWithoutRedisIT}) bunu {@value #CONTAINER}{@code =false}
 * ile kapatır; adresi kendisi verir.
 */
public final class ReservationRedisContextCustomizerFactory implements ContextCustomizerFactory {

    static final String NAMESPACE = "reservation.redis.namespace";
    static final String PROPERTY_SOURCE_NAME = "reservationRedisTestcontainer";

    /** {@code false} ise container bağlanmaz (ADR-0033). */
    public static final String CONTAINER = "reservation.test.redis.container";

    @Override
    public @Nullable ContextCustomizer createContextCustomizer(
            Class<?> testClass, List<ContextConfigurationAttributes> configAttributes) {
        return new Customizer();
    }

    /** Durumsuz: her test bağlamında eşit sayılır, Spring'in bağlam önbelleği bozulmaz. */
    private static final class Customizer implements ContextCustomizer {

        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration mergedConfig) {
            var environment = context.getEnvironment();
            String namespace = environment.getProperty(NAMESPACE);
            if (namespace == null || !environment.getProperty(CONTAINER, Boolean.class, true)) {
                return;
            }
            environment
                    .getPropertySources()
                    .addFirst(new MapPropertySource(
                            PROPERTY_SOURCE_NAME,
                            Map.of(
                                    "spring.data.redis.host", ReservationRedis.host(),
                                    "spring.data.redis.port", ReservationRedis.port(),
                                    "spring.data.redis.password", ReservationRedis.password(namespace))));
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Customizer;
        }

        @Override
        public int hashCode() {
            return Customizer.class.hashCode();
        }
    }
}
