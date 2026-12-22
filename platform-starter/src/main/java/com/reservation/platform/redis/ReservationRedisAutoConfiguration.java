package com.reservation.platform.redis;

import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import java.time.Duration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis kullanan serviste anahtar adları ({@link RedisNamespace}, ADR-0029) ve devre kesicili şablon
 * ({@link ResilientStringRedisTemplate}, ADR-0070) ve Lettuce'un bağlantı davranışı ({@link LettuceClientOptions},
 * ADR-0073). Bağlantıyı Spring Boot kurar; ayarları {@link RedisDefaultsEnvironmentPostProcessor}'dan gelir. Spring Data Redis'i servis getirir (build-logic
 * {@code reservation.redis}); gateway'de yoktur.
 *
 * <p>Şablon Boot'unkinden önce tanımlanır ({@code before = DataRedisAutoConfiguration}): Boot kendi
 * {@code stringRedisTemplate}'ini yalnızca yoksa kurar, bizimkini görünce kurmaz. Servis kendi {@link StringRedisTemplate}
 * bean'ini verirse bu da kurulmaz (devresiz kalır; bilerek).
 */
@AutoConfiguration(before = DataRedisAutoConfiguration.class, after = ReservationResilienceAutoConfiguration.class)
@ConditionalOnClass(RedisConnectionFactory.class)
@ConditionalOnProperty(RedisDefaultsEnvironmentPostProcessor.NAMESPACE)
@EnableConfigurationProperties(RedisResilienceProperties.class)
public class ReservationRedisAutoConfiguration {

    @Bean
    RedisNamespace reservationRedisNamespace(Environment environment) {
        return new RedisNamespace(environment.getRequiredProperty(RedisDefaultsEnvironmentPostProcessor.NAMESPACE));
    }

    @Bean
    @ConditionalOnMissingBean(StringRedisTemplate.class)
    StringRedisTemplate stringRedisTemplate(
            RedisConnectionFactory connectionFactory,
            RedisResilienceProperties properties,
            ReservationCircuitBreakers breakers) {
        return new ResilientStringRedisTemplate(connectionFactory, breakers, properties.circuitBreaker());
    }

    /** Lettuce olan serviste (Boot'un varsayılan sürücüsü): kopukken ret, keepalive (ADR-0073). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {
                "io.lettuce.core.ClientOptions",
                "org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer"
            })
    static final class Lettuce {

        @Bean
        LettuceClientOptionsBuilderCustomizer reservationLettuceClientOptions(Environment environment) {
            // Boot'un bağlantı süresi, ortamdan: DataRedisProperties bean'i Boot'un yapılandırması olmadan yok.
            return new LettuceClientOptions(Binder.get(environment)
                    .bind("spring.data.redis.connect-timeout", Duration.class)
                    .orElse(null));
        }
    }
}
