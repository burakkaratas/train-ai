package com.reservation.platform.messaging;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Olayların ayarı ({@code reservation.kafka.*}, ADR-0072). İstemci adı ({@code reservation.kafka.client-id})
 * varsayılanları açar ve ayrı okunur ({@link KafkaDefaultsEnvironmentPostProcessor}); burada tüketicinin yeniden denemesi
 * ve yayının devre kesicisi.
 *
 * @param retry dinleyici hata verince aynı mesajın bloklayan yeniden denemesi; denemeler bitince mesaj DLT'ye
 * @param circuitBreaker yayının devresi ({@link KafkaPublishCircuit}); varsayılanlar HTTP ve Redis devreleriyle aynı:
 *     son 10 gönderimin yarısı ulaşılamamaysa 10 s açık
 */
@ConfigurationProperties("reservation.kafka")
public record KafkaMessagingProperties(
        @DefaultValue Retry retry, @DefaultValue CircuitBreakerSettings circuitBreaker) {

    /**
     * Üstel bekleme: varsayılanla 0,5 s, 1 s, 2 s; dört denemede yaklaşık 3,5 s. Bu sürede bölümün sonraki mesajları
     * bekler (sıra korunur); geçici hata (veritabanı, SMTP) çoğunlukla geçer. Okunamayan mesaj beklemeden DLT'ye.
     *
     * @param attempts ilk denemeden sonraki yeniden deneme sayısı
     * @param initialInterval ilk bekleme
     * @param multiplier her denemede beklemenin çarpanı
     * @param maxInterval en uzun bekleme
     */
    public record Retry(
            @DefaultValue("3") int attempts,
            @DefaultValue("500ms") Duration initialInterval,
            @DefaultValue("2.0") double multiplier,
            @DefaultValue("5s") Duration maxInterval) {}
}
