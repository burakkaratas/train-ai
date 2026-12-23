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
 * Okuma modeli kullanan servisin (reporting-service) her Spring testini {@link ReservationClickHouse}'a bağlar
 * (ADR-0079). Servis testleri hiçbir şey yazmaz: {@code META-INF/spring.factories} ile Spring TestContext her test bağlamı
 * için bunu çağırır.
 *
 * <p>Ölçüt servisin kendi ayarı: ortamda {@value #DATABASE} varsa container başlatılır, adres ve üç kullanıcının parolası
 * en yüksek öncelikle oraya çevrilir. Ayar yoksa (öbür servisler, platform-starter'ın kendi Spring testleri) hiçbir şey
 * yapılmaz, container da başlamaz.
 */
public final class ReservationClickHouseContextCustomizerFactory implements ContextCustomizerFactory {

    static final String DATABASE = "reservation.clickhouse.database";
    static final String PROPERTY_SOURCE_NAME = "reservationClickHouseTestcontainer";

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
            if (environment.getProperty(DATABASE) == null) {
                return;
            }
            environment
                    .getPropertySources()
                    .addFirst(new MapPropertySource(
                            PROPERTY_SOURCE_NAME,
                            Map.of(
                                    "reservation.clickhouse.url", ReservationClickHouse.serverUrl(),
                                    "reservation.clickhouse.owner.password",
                                            ReservationClickHouse.password(ReservationClickHouse.OWNER),
                                    "reservation.clickhouse.ingest.password",
                                            ReservationClickHouse.password(ReservationClickHouse.INGEST),
                                    "reservation.clickhouse.reader.password",
                                            ReservationClickHouse.password(ReservationClickHouse.READER))));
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
