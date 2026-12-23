package com.reservation.saga.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Saga ayarları (ADR-0076). Zaman aşımı işinin aralığı {@code reservation.saga.timeout-interval} (5 s, işin
 * yapılandırmasında).
 *
 * @param stepTimeout bir adımın yanıtı için beklenen süre; geçince komut yeniden gönderilir (her denemede iki katı,
 *     en çok 5 dk)
 */
@ConfigurationProperties("reservation.saga")
public record SagaProperties(@DefaultValue("30s") Duration stepTimeout) {}
