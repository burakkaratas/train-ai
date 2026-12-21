package com.reservation.platform.client;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.service.invoker.HttpExchangeAdapter;
import org.springframework.web.service.invoker.HttpExchangeAdapterDecorator;
import org.springframework.web.service.invoker.HttpRequestValues;

/**
 * Servisler arası çağrıyı yeniden dener ve devre kesiciden geçirir (ADR-0069). {@link TranslatingExchangeAdapter}'ın
 * üstüne sarılır: buraya yalnızca açık tipler gelir ({@link ApiCallException}), karar onlara bakar.
 *
 * <p>Sıra, dıştan içe: <b>yeniden deneme</b> → <b>devre kesici</b> → çeviri → çağrı. Her deneme devreden ayrı geçer ve
 * ayrı sayılır; devre açıkken ilk deneme bile reddedilir ve yeniden denenmez (süreyi devre belirler, {@code Retry-After}).
 *
 * <ul>
 *   <li><b>Yeniden denenen:</b> ulaşılamama ({@code PLT-API-0001}: bağlantı reddi, zaman aşımı, kopan bağlantı) ve karşı
 *       servisin 503'ü. Her çağrı denenir, yöntem ayrımı yok: servisler arası her uç nokta idempotent tasarlanır
 *       (ADR-0042 satış onayı, ADR-0047 {@code Idempotency-Key}, iade ve sağlayıcı yazma tekrarlanabilir), bu bir kuraldır.
 *       4xx, diğer 5xx ve okunamayan yanıt ({@code PLT-API-0003}) denenmez: yeniden denemek düzeltmez.
 *   <li><b>Devreye sayılan:</b> ulaşılamama ve 5xx düşüş; 4xx ve okunamayan yanıt başarı sayılır (servis ayakta).
 *   <li><b>Devre açıkken:</b> {@link ApiCallException} {@code PLT-API-0004}, {@link ApiCallException#retryAfter()}
 *       devrenin bekleme süresi; hata işleyicisi 503 ve {@code Retry-After} yazar.
 * </ul>
 */
public final class ResilientExchangeAdapter extends HttpExchangeAdapterDecorator {

    private final String service;
    private final RetryTemplate retry;
    private final CircuitBreaker breaker;

    ResilientExchangeAdapter(
            HttpExchangeAdapter translated, String service, RetryTemplate retry, CircuitBreaker breaker) {
        super(translated);
        this.service = service;
        this.retry = retry;
        this.breaker = breaker;
    }

    @Override
    public void exchange(HttpRequestValues values) {
        guarded(() -> {
            super.exchange(values);
            return null;
        });
    }

    @Override
    public HttpHeaders exchangeForHeaders(HttpRequestValues values) {
        return required(guarded(() -> super.exchangeForHeaders(values)));
    }

    @Override
    public <T> @Nullable T exchangeForBody(HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
        return guarded(() -> super.exchangeForBody(values, bodyType));
    }

    @Override
    public ResponseEntity<Void> exchangeForBodilessEntity(HttpRequestValues values) {
        return required(guarded(() -> super.exchangeForBodilessEntity(values)));
    }

    @Override
    public <T> ResponseEntity<T> exchangeForEntity(HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
        return required(guarded(() -> super.exchangeForEntity(values, bodyType)));
    }

    private <T> @Nullable T guarded(Supplier<@Nullable T> exchange) {
        Retryable<@Nullable T> attempt = new Retryable<>() {
            @Override
            public @Nullable T execute() {
                return throughBreaker(exchange);
            }

            @Override
            public String getName() {
                return service;
            }
        };
        try {
            return retry.execute(attempt);
        } catch (RetryException exhausted) {
            throw lastFailure(exhausted);
        }
    }

    private <T> @Nullable T throughBreaker(Supplier<@Nullable T> exchange) {
        try {
            return breaker.executeSupplier(exchange);
        } catch (CallNotPermittedException open) {
            throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE, open, waitInOpenState());
        }
    }

    /** Devrenin açık kaldığı süre: ilk açılıştaki bekleme (sabit aralık, ADR-0069). */
    private Duration waitInOpenState() {
        return Duration.ofMillis(breaker.getCircuitBreakerConfig()
                .getWaitIntervalFunctionInOpenState()
                .apply(1));
    }

    /** Denemeler bitti (ya da hata denenecek türden değildi): son hata olduğu gibi çağırana gider. */
    private static RuntimeException lastFailure(RetryException exhausted) {
        Throwable last = exhausted.getLastException();
        return switch (last) {
            case RuntimeException failure -> failure;
            case Error error -> throw error;
            case null, default -> new SystemException(PlatformErrorCodes.UNEXPECTED, exhausted);
        };
    }

    private static <T> T required(@Nullable T value) {
        if (value == null) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        }
        return value;
    }
}
