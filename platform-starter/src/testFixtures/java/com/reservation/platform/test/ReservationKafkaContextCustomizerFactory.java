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
 * Kafka kullanan servisin her Spring testini {@link ReservationKafka}'ya bağlar (ADR-0072). Servis testleri hiçbir şey
 * yazmaz: {@code META-INF/spring.factories} ile Spring TestContext her test bağlamı için bunu çağırır.
 *
 * <p>Ölçüt servisin kendi ayarı: ortamda {@code reservation.kafka.client-id} varsa container'lar başlatılır, broker ve
 * kayıt servisinin adresi en yüksek öncelikle oraya çevrilir. Ayar yoksa hiçbir şey yapılmaz, container da başlamaz.
 * Kafka'ya ulaşılamayan servisi sınayan test bunu {@value #CONTAINER}{@code =false} ile kapatır; adresi kendisi verir.
 */
public final class ReservationKafkaContextCustomizerFactory implements ContextCustomizerFactory {

    static final String CLIENT_ID = "reservation.kafka.client-id";
    static final String PROPERTY_SOURCE_NAME = "reservationKafkaTestcontainer";

    /** {@code false} ise container bağlanmaz. */
    public static final String CONTAINER = "reservation.test.kafka.container";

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
            if (environment.getProperty(CLIENT_ID) == null
                    || !environment.getProperty(CONTAINER, Boolean.class, true)) {
                return;
            }
            environment
                    .getPropertySources()
                    .addFirst(new MapPropertySource(
                            PROPERTY_SOURCE_NAME,
                            Map.of(
                                    "spring.kafka.bootstrap-servers", ReservationKafka.bootstrapServers(),
                                    "spring.kafka.properties.apicurio.registry.url", ReservationKafka.registryUrl())));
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
