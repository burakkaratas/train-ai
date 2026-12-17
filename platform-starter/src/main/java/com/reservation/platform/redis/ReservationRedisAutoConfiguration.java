package com.reservation.platform.redis;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/**
 * Redis kullanan serviste anahtar adları ({@link RedisNamespace}, ADR-0029). Bağlantıyı Spring Boot kurar; ayarları
 * {@link RedisDefaultsEnvironmentPostProcessor}'dan gelir. Spring Data Redis'i servis getirir (build-logic
 * {@code reservation.redis}); gateway'de yoktur.
 */
@AutoConfiguration
@ConditionalOnClass(RedisConnectionFactory.class)
@ConditionalOnProperty(RedisDefaultsEnvironmentPostProcessor.NAMESPACE)
public class ReservationRedisAutoConfiguration {

    @Bean
    RedisNamespace reservationRedisNamespace(Environment environment) {
        return new RedisNamespace(environment.getRequiredProperty(RedisDefaultsEnvironmentPostProcessor.NAMESPACE));
    }
}
