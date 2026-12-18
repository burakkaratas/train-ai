package com.reservation.platform.idempotency;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tekrarlanabilir isteklerin ayarı ({@code reservation.idempotency.*}, ADR-0047).
 *
 * @param retention bir anahtar bu süre boyunca hatırlanır; sonra aynı anahtarla gelen istek yeni bir istektir. İstemcinin
 *     yeniden deneme penceresinden uzun olmalı.
 */
@ConfigurationProperties("reservation.idempotency")
public record IdempotencyProperties(@DefaultValue("24h") Duration retention) {}
