package com.reservation.platform.persistence;

import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;

/**
 * Veritabanı olan serviste platformun migration'ları (ADR-0026): {@link PlatformMigrations}. Şeması olmayan projede
 * (gateway) ve Flyway'siz classpath'te devreye girmez.
 *
 * <p>{@code @DataJpaTest} gibi dilim testlerine de eklenir
 * ({@code META-INF/spring/...AutoConfigureDataJpa.imports}): dilim testindeki şema uygulamanınkiyle aynıdır.
 */
@AutoConfiguration(before = FlywayAutoConfiguration.class)
@ConditionalOnClass(Flyway.class)
@ConditionalOnProperty(PersistenceDefaultsEnvironmentPostProcessor.SCHEMA)
public final class ReservationPersistenceAutoConfiguration {

    @Bean
    FlywayMigrationStrategy reservationPlatformMigrations() {
        return new PlatformMigrations();
    }
}
