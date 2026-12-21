package com.reservation.platform.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Servisler arası çağrının dayanıklılık ayarı ({@code reservation.client.*}, ADR-0069). Varsayılanlar bütün servislerde
 * aynı; bir servis kendi {@code application.yaml}'ında değiştirebilir, testler kısa sürelerle çalıştırır.
 *
 * @param retry yeniden deneme: her HTTP Interface çağrısı için, yalnızca ulaşılamama ({@code PLT-API-0001}) ve 503'te
 * @param circuitBreaker devre kesici: HTTP Interface grubu (karşı servis) başına bir tane
 */
@ConfigurationProperties("reservation.client")
public record ServiceClientResilienceProperties(
        @DefaultValue Retry retry, @DefaultValue Breaker circuitBreaker) {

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

    /**
     * Devre kesici (Resilience4j, sayı tabanlı kayan pencere). Kapalıyken son {@code slidingWindowSize} çağrının
     * {@code failureRateThreshold}'u düşerse (en az {@code minimumNumberOfCalls} çağrı olduktan sonra) açılır; açıkken
     * çağrı denenmeden reddedilir ({@code PLT-API-0004}, 503, {@code Retry-After}); {@code waitDurationInOpenState}
     * sonra yarı açık: {@code permittedNumberOfCallsInHalfOpenState} deneme çağrısı geçer, hepsi başarılıysa kapanır,
     * oran yine aşılırsa yeniden açılır.
     *
     * @param slidingWindowSize oranın hesaplandığı son çağrı sayısı
     * @param minimumNumberOfCalls oran hesaplanmadan önce gereken çağrı sayısı
     * @param failureRateThreshold yüzde; bu ve üstünde devre açılır
     * @param waitDurationInOpenState açık kaldığı süre; yanıtın {@code Retry-After} başlığı da bu
     * @param permittedNumberOfCallsInHalfOpenState yarı açıkken geçirilen deneme çağrısı sayısı
     */
    public record Breaker(
            @DefaultValue("10") int slidingWindowSize,
            @DefaultValue("5") int minimumNumberOfCalls,
            @DefaultValue("50") float failureRateThreshold,
            @DefaultValue("10s") Duration waitDurationInOpenState,
            @DefaultValue("2") int permittedNumberOfCallsInHalfOpenState) {}
}
