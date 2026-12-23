package com.reservation.platform.ratelimit;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * İstek sınırlarının ayarı ({@code reservation.rate-limit.*}, ADR-0077). Sınır adıyla seçilir; gateway'de rota başına
 * ({@code RateLimit=api}):
 *
 * <pre>{@code
 * reservation:
 *   rate-limit:
 *     policies:
 *       api:
 *         limit: 600
 *         window: 1m
 * }</pre>
 *
 * @param policies ad → sınır
 */
@ConfigurationProperties("reservation.rate-limit")
public record RateLimitProperties(@DefaultValue Map<String, RateLimitPolicy> policies) {}
