package com.reservation.platform.messaging;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.apache.kafka.common.errors.RetriableException;
import org.jspecify.annotations.Nullable;

/**
 * Olay yayınının devre kesicisi (ADR-0072; HTTP ve Redis devreleriyle aynı kayıt, log ve sayaçlar: ADR-0069,
 * ADR-0070). Broker'a ulaşılamazken her gönderim adresi {@code max.block.ms} (2 s) bekler ve isteği o kadar tutar;
 * devre açılınca gönderim ağa çıkmadan {@link CallNotPermittedException}'la düşer, istek beklemez.
 *
 * <p>Düşüş yalnızca ulaşılamama: Kafka'nın yeniden denenebilir hataları ({@code TimeoutException},
 * {@code NetworkException}...) ve kayıt servisine bağlantının G/Ç hatası. Şemanın reddi ya da serileştirme hatası
 * başarıdır: karşı taraf ayakta; devre yokluğu ölçer, yayının doğruluğunu değil.
 *
 * <p>Devre olayın kaybolmasını önlemez, yalnızca bekleyişi kısaltır; kalıcı çözüm outbox (step-10).
 */
public final class KafkaPublishCircuit {

    /** Devrenin adı: log ve metriklerde {@code service}. */
    public static final String NAME = "kafka";

    private final CircuitBreaker breaker;

    public KafkaPublishCircuit(ReservationCircuitBreakers breakers, CircuitBreakerSettings settings) {
        this.breaker = breakers.circuitBreaker(NAME, settings, KafkaPublishCircuit::isUnreachable);
    }

    /**
     * Gönderimi devreden geçirir. Devre açıksa gönderim çağrılmaz, future {@link CallNotPermittedException}'la düşer.
     * Gönderim fırlatırsa ya da future'ı düşerse hata devreye yazılır ve future'dan döner (fırlatılmaz).
     *
     * @param send {@code KafkaTemplate.send(...)}
     */
    public <T> CompletableFuture<T> send(Supplier<CompletableFuture<T>> send) {
        if (!breaker.tryAcquirePermission()) {
            return CompletableFuture.failedFuture(CallNotPermittedException.createCallNotPermittedException(breaker));
        }
        long start = breaker.getCurrentTimestamp();
        CompletableFuture<T> sent;
        try {
            sent = send.get();
        } catch (RuntimeException failure) {
            record(start, failure);
            return CompletableFuture.failedFuture(failure);
        }
        return sent.whenComplete((_, failure) -> record(start, failure));
    }

    /** Devre; testler durumunu buradan okur ve sıfırlar. */
    public CircuitBreaker circuitBreaker() {
        return breaker;
    }

    private void record(long start, @Nullable Throwable failure) {
        long elapsed = breaker.getCurrentTimestamp() - start;
        if (failure == null) {
            breaker.onSuccess(elapsed, breaker.getTimestampUnit());
        } else {
            breaker.onError(elapsed, breaker.getTimestampUnit(), failure);
        }
    }

    /** Broker'a ya da kayıt servisine ulaşılamadı mı (yeniden denenebilir hata ya da G/Ç); outbox da bunu sorar. */
    public static boolean isUnreachable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof RetriableException || cause instanceof IOException) {
                return true;
            }
        }
        return false;
    }
}
