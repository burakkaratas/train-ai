package com.reservation.platform.idempotency;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tekrarlanabilir istekler (ADR-0047), veritabanı olan her serviste: {@link IdempotentRequests} bean'i. Tablosu
 * ({@code idempotent_request}) platformun migration'larıyla her servisin şemasında açılır (ADR-0026).
 */
@AutoConfiguration(
        after = JdbcClientAutoConfiguration.class,
        afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")
@ConditionalOnClass(JdbcClient.class)
@ConditionalOnProperty("reservation.persistence.schema")
@EnableConfigurationProperties(IdempotencyProperties.class)
public final class ReservationIdempotencyAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({JdbcClient.class, JsonMapper.class})
    IdempotentRequests reservationIdempotentRequests(
            JdbcClient jdbc, JsonMapper json, IdempotencyProperties properties) {
        return new IdempotentRequests(jdbc, json, properties.retention());
    }
}
