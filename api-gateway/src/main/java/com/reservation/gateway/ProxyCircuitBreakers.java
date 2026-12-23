package com.reservation.gateway;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuit;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Gateway'in proxy'sinde servis başına devre kesici (ADR-0077). Devreler platformun ortak kaydından
 * ({@link ReservationCircuitBreakers}, ADR-0069): log, metrik ({@code service} = servisin adı) ve ayar
 * ({@code reservation.client.circuit-breaker.*}) servisler arası çağrıyla aynı. Spring Cloud CircuitBreaker
 * kullanılmaz: çağrıyı ayrı thread'de koşar, iz ve MDC o thread'e geçmez, ayar ikinci bir yerde durur.
 *
 * <p><b>Düşüş sayılan:</b> servise ulaşılamaması ({@code PLT-API-0001}, {@link TranslatingProxyExchange}) ve servisin
 * 5xx yanıtı. 4xx başarıdır: servis ayakta ve karar veriyor.
 *
 * <p><b>Devre açıkken</b> istek servise gitmez: 503 {@code PLT-API-0004}, {@code Retry-After} devrenin bekleme
 * süresi. Çağrı aynı thread'de, filtrenin içinde koşar.
 */
final class ProxyCircuitBreakers {

    private final ReservationCircuitBreakers breakers;
    private final CircuitBreakerSettings settings;

    ProxyCircuitBreakers(ReservationCircuitBreakers breakers, CircuitBreakerSettings settings) {
        this.breakers = breakers;
        this.settings = settings;
    }

    /** İsteği servisin devresinden geçirir. */
    ServerResponse handle(String service, ServerRequest request, HandlerFunction<ServerResponse> next)
            throws Exception {
        return circuit(service).execute(() -> next.handle(request));
    }

    /** Servisin devresi; testler durumu buradan okur. */
    ReservationCircuit circuit(String service) {
        return breakers.circuit(
                service, settings, ProxyCircuitBreakers::isUnreachable, ProxyCircuitBreakers::isServerError);
    }

    static boolean isUnreachable(Throwable failure) {
        return failure instanceof ApiCallException api && PlatformErrorCodes.DOWNSTREAM_UNREACHABLE.equals(api.code());
    }

    static boolean isServerError(Object result) {
        return result instanceof ServerResponse response
                && response.statusCode().is5xxServerError();
    }
}
