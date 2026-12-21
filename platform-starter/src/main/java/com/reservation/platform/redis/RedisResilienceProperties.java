package com.reservation.platform.redis;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Redis çağrısının devre kesici ayarı ({@code reservation.redis.circuit-breaker.*}, ADR-0070). Varsayılanlar servisler
 * arası çağrınınkiyle aynı ({@link CircuitBreakerSettings}): son 10 komutun yarısı ulaşılamama ya da komut süresiyse
 * devre 10 s açılır; açıkken komut denenmez, {@link RedisCircuitOpenException} anında fırlar ve çağıran yedek yoluna
 * düşer. Önek ({@code reservation.redis.namespace}) ayrı okunur ({@link RedisDefaultsEnvironmentPostProcessor}).
 *
 * @param circuitBreaker devre kesici: Redis başına (servisin tek Redis'i var, ADR-0029) bir tane
 */
@ConfigurationProperties("reservation.redis")
public record RedisResilienceProperties(@DefaultValue CircuitBreakerSettings circuitBreaker) {}
