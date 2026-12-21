package com.reservation.platform.client;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Servisler arası çağrının dayanıklılık ayarı ({@code reservation.client.*}, ADR-0069). Varsayılanlar bütün servislerde
 * aynı; bir servis kendi {@code application.yaml}'ında değiştirebilir, testler kısa sürelerle çalıştırır.
 *
 * @param retry yeniden deneme: her HTTP Interface çağrısı için, yalnızca ulaşılamama ({@code PLT-API-0001}) ve 503'te
 * @param circuitBreaker devre kesici: HTTP Interface grubu (karşı servis) başına bir tane; ayar kaydı Redis'in
 *     devresiyle ortak ({@link CircuitBreakerSettings}, ADR-0070)
 */
@ConfigurationProperties("reservation.client")
public record ServiceClientResilienceProperties(
        @DefaultValue Retry retry, @DefaultValue CircuitBreakerSettings circuitBreaker) {

    /**
     * Yeniden deneme (Spring Framework 7 {@code RetryPolicy}). Bütçe: her deneme bağlanma + okuma süresi kadar sürebilir
     * (platform varsayılanı 1 + 2 saniye, ADR-0041); {@code 1 + maxRetries} deneme ve aradaki beklemeler toplanır:
     * varsayılanlarla en çok 3 × 3 s + 0,1 + 0,2 s ≈ 9,3 s.
     *
     * @param maxRetries ilk denemeden sonra en çok kaç yeniden deneme; 0 kapatır
     * @param delay ilk yeniden denemeden önceki bekleme
     * @param multiplier her beklemenin bir öncekine oranı (üstel geri çekilme)
     * @param maxDelay beklemenin üst sınırı
     * @param jitter beklemeye eklenen ya da çıkarılan rastgele pay; kopyalar aynı anda yeniden denemesin
     */
    public record Retry(
            @DefaultValue("2") int maxRetries,
            @DefaultValue("100ms") Duration delay,
            @DefaultValue("2.0") double multiplier,
            @DefaultValue("1s") Duration maxDelay,
            @DefaultValue("50ms") Duration jitter) {}
}
