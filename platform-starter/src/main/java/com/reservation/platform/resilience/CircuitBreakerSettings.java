package com.reservation.platform.resilience;

import java.time.Duration;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Bir devre kesicinin ayarı (Resilience4j, sayı tabanlı kayan pencere; ADR-0069, ADR-0070, ADR-0072). Kapalıyken son
 * {@code slidingWindowSize} çağrının {@code failureRateThreshold}'u düşerse (en az {@code minimumNumberOfCalls} çağrı
 * olduktan sonra) açılır; açıkken çağrı denenmeden reddedilir; {@code waitDurationInOpenState} sonra yarı açık:
 * {@code permittedNumberOfCallsInHalfOpenState} deneme çağrısı geçer, hepsi başarılıysa kapanır, biri düşerse yeniden
 * açılır. Aynı kayıt servisler arası çağrının ({@code reservation.client.circuit-breaker.*}), Redis'in
 * ({@code reservation.redis.circuit-breaker.*}) ve olay yayınının ({@code reservation.kafka.circuit-breaker.*})
 * devresini ayarlar.
 *
 * @param slidingWindowSize oranın hesaplandığı son çağrı sayısı
 * @param minimumNumberOfCalls oran hesaplanmadan önce gereken çağrı sayısı
 * @param failureRateThreshold yüzde; bu ve üstünde devre açılır
 * @param waitDurationInOpenState açık kaldığı süre; HTTP yanıtının {@code Retry-After} başlığı da bu
 * @param permittedNumberOfCallsInHalfOpenState yarı açıkken geçirilen deneme çağrısı sayısı
 */
public record CircuitBreakerSettings(
        @DefaultValue("10") int slidingWindowSize,
        @DefaultValue("5") int minimumNumberOfCalls,
        @DefaultValue("50") float failureRateThreshold,
        @DefaultValue("10s") Duration waitDurationInOpenState,
        @DefaultValue("2") int permittedNumberOfCallsInHalfOpenState) {

    /** Ayar dosyasındaki varsayılanların aynısı; testler ve elle kurulan şablonlar için. */
    public static CircuitBreakerSettings defaults() {
        return new CircuitBreakerSettings(10, 5, 50, Duration.ofSeconds(10), 2);
    }
}
