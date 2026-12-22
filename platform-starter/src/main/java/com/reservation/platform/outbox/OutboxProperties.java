package com.reservation.platform.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox'ın ayarları (ADR-0075), {@code reservation.outbox}.
 *
 * @param pollInterval yayınlayıcının taramaları arası; commit sonrası uyandırma kaçarsa (başka pod kilidi tutuyordu,
 *     Kafka kapalıydı, uygulama çöktü) olay en geç bu kadar sonra gider
 * @param batchSize bir işlemde gönderilen en çok olay
 * @param sendTimeout bir partinin Kafka onayını bekleme süresi; üreticinin {@code delivery.timeout.ms}'inden uzun
 * @param retention gönderilmiş satırın saklanma süresi; sonra temizlik işi siler
 * @param purgeInterval temizlik işinin aralığı
 */
@ConfigurationProperties("reservation.outbox")
public record OutboxProperties(
        @DefaultValue("1s") Duration pollInterval,
        @DefaultValue("100") int batchSize,
        @DefaultValue("15s") Duration sendTimeout,
        @DefaultValue("7d") Duration retention,
        @DefaultValue("1h") Duration purgeInterval) {}
