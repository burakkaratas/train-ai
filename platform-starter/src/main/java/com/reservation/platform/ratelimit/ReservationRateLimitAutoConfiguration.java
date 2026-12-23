package com.reservation.platform.ratelimit;

import com.reservation.platform.redis.RedisNamespace;
import com.reservation.platform.redis.ReservationRedisAutoConfiguration;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * İstek sınırı (ADR-0077): Redis'i olan serviste ({@link RedisNamespace} ve şablon varsa) {@link RateLimiter}. Sınırları
 * servis verir ({@code reservation.rate-limit.policies}); vermezse sınıf durur, kullanılmaz.
 */
@AutoConfiguration(
        after = {
            ReservationRedisAutoConfiguration.class,
            DataRedisAutoConfiguration.class,
            OpenTelemetrySdkAutoConfiguration.class
        })
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnBean({RedisNamespace.class, StringRedisTemplate.class})
@EnableConfigurationProperties(RateLimitProperties.class)
public class ReservationRateLimitAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    RateLimiter reservationRateLimiter(
            StringRedisTemplate redis,
            RedisNamespace namespace,
            RateLimitProperties properties,
            ObjectProvider<Clock> clock,
            ObjectProvider<OpenTelemetry> openTelemetry) {
        return new RateLimiter(
                redis,
                namespace,
                properties,
                clock.getIfUnique(Clock::systemUTC),
                openTelemetry.getIfAvailable(OpenTelemetry::noop));
    }
}
