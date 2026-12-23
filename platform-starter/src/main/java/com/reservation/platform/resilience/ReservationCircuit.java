package com.reservation.platform.resilience;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/**
 * Bir devre kesicinin servislere açık yüzü (ADR-0077): çağrıyı devreden geçirir, Resilience4j tipini göstermez.
 * Sonucu da düşüş sayılabilir (gateway'in proxy'sinde servisin 5xx yanıtı). {@link ReservationCircuitBreakers#circuit}
 * kurar; log ve metrikler ortak kayıtta.
 *
 * <p>Çağrı aynı thread'de koşar: iz, MDC ve güvenlik bağlamı olduğu gibi kalır.
 */
public final class ReservationCircuit {

    private final CircuitBreaker breaker;

    ReservationCircuit(CircuitBreaker breaker) {
        this.breaker = breaker;
    }

    /** Devreden geçen çağrı; checked exception atabilir (ör. {@code HandlerFunction}). */
    @FunctionalInterface
    public interface Call<T> {
        T call() throws Exception;
    }

    /**
     * Çağrıyı devreden geçirir. Devre açıksa çağrı denenmez: {@link ApiCallException} {@code PLT-API-0004} (503),
     * {@code Retry-After} devrenin bekleme süresi. Hata ve sonuç devreye bildirilir; hangisinin düşüş olduğuna devrenin
     * yüklemleri karar verir.
     */
    public <T extends @Nullable Object> T execute(Call<T> call) throws Exception {
        if (!breaker.tryAcquirePermission()) {
            throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE, null, waitInOpenState());
        }
        long start = breaker.getCurrentTimestamp();
        TimeUnit unit = breaker.getTimestampUnit();
        T result;
        try {
            result = call.call();
        } catch (Exception failure) {
            breaker.onError(breaker.getCurrentTimestamp() - start, unit, failure);
            throw failure;
        }
        breaker.onResult(breaker.getCurrentTimestamp() - start, unit, result);
        return result;
    }

    /** Devrenin açık kaldığı süre: ilk açılıştaki bekleme (sabit aralık, ADR-0069). */
    public Duration waitInOpenState() {
        return Duration.ofMillis(breaker.getCircuitBreakerConfig()
                .getWaitIntervalFunctionInOpenState()
                .apply(1));
    }

    /** Durumun adı küçük harfle ({@code closed}, {@code open}, {@code half_open}); metriklerdeki {@code state} ile aynı. */
    public String state() {
        return breaker.getState().name().toLowerCase(Locale.ROOT);
    }

    /** Devreyi kapalıya döndürür, pencereyi boşaltır; testler için. */
    public void reset() {
        breaker.reset();
    }
}
