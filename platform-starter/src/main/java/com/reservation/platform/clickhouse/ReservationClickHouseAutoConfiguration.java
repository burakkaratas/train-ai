package com.reservation.platform.clickhouse;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.support.ResourcePatternResolver;

/**
 * Okuma modeli (ADR-0079, ADR-0080): ClickHouse adresi verilmişse ({@code reservation.clickhouse.url}) ve JDBC v2
 * sürücüsü classpath'teyse, göçler açılışta uygulanır ({@link ClickHouseMigrator}). Şemayı kullanan bean'ler
 * {@link ClickHouseMigrator}'a bağlanır: şema hazır olmadan açılmazlar.
 */
@AutoConfiguration
@ConditionalOnClass(name = "com.clickhouse.jdbc.Driver")
@ConditionalOnProperty("reservation.clickhouse.url")
@EnableConfigurationProperties(ClickHouseProperties.class)
public class ReservationClickHouseAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBooleanProperty(name = "reservation.clickhouse.migrations.enabled", matchIfMissing = true)
    ClickHouseMigrator reservationClickHouseMigrator(
            ClickHouseProperties properties, ResourcePatternResolver resources) {
        return new ClickHouseMigrator(
                properties,
                ClickHouseMigrations.load(resources, properties.migrations().location()));
    }
}
