package com.reservation.platform.redis;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.Serial;
import java.util.Locale;
import org.springframework.data.redis.RedisConnectionFailureException;

/**
 * Redis'in devresi açık: komut denenmedi (ADR-0070). {@link RedisConnectionFailureException}'ın alt tipi, çünkü
 * çağıran için anlamı aynıdır: Redis şu an yok, yedek yola düş (ADR-0032'nin {@code Unavailable} sonucu). Mevcut
 * {@code catch (DataAccessException)} blokları değişmeden bunu da yakalar; fark yalnızca sürededir: komut süresi (1 s)
 * beklenmez.
 */
public class RedisCircuitOpenException extends RedisConnectionFailureException {

    @Serial
    private static final long serialVersionUID = 1L;

    private RedisCircuitOpenException(String message) {
        super(message);
    }

    /**
     * Açık devrenin reddi. Nesneyi burada kurmak mimari kuralın gereği: üretim kodu yalnızca hata modelinin dört
     * tipini kurar ({@code ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN}); bu tip ise çerçevenin ({@code DataAccessException})
     * dilinde konuşur, çünkü yakalayan yer Spring Data Redis'in hatasını bekler.
     */
    static RedisCircuitOpenException open(CircuitBreaker breaker) {
        return new RedisCircuitOpenException(String.format(
                Locale.ROOT,
                "Redis devresi açık, komut denenmedi; %d ms sonra yeniden denenecek",
                breaker.getCircuitBreakerConfig()
                        .getWaitIntervalFunctionInOpenState()
                        .apply(1)));
    }
}
