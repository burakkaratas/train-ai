package com.reservation.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;

/** Yayının devresi (ADR-0072): ulaşılamama açar, açıkken gönderim çağrılmaz; şema ya da serileştirme hatası açmaz. */
class KafkaPublishCircuitTest {

    private final KafkaPublishCircuit circuit = new KafkaPublishCircuit(
            ReservationCircuitBreakers.noop(), new CircuitBreakerSettings(4, 4, 50, Duration.ofMinutes(1), 1));

    private final AtomicInteger sends = new AtomicInteger();

    @Test
    void aSuccessfulSendIsReturnedAsIs() {
        CompletableFuture<String> sent = circuit.send(() -> {
            sends.incrementAndGet();
            return CompletableFuture.completedFuture("ok");
        });

        assertThat(sent).isCompletedWithValue("ok");
        assertThat(circuit.circuitBreaker().getMetrics().getNumberOfSuccessfulCalls())
                .isOne();
    }

    /** Broker yokken: gönderim 2 s bekleyip düşer; dört düşüşten sonra devre açık, beşinci gönderim çağrılmaz. */
    @Test
    void anUnreachableBrokerOpensTheCircuitAndTheNextSendIsNotCalled() {
        for (int i = 0; i < 4; i++) {
            assertThat(failingWith(new KafkaException("send failed", new TimeoutException("not in metadata"))))
                    .isCompletedExceptionally();
        }
        assertThat(circuit.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        CompletableFuture<String> rejected = failingWith(new TimeoutException("unused"));

        assertThat(sends).hasValue(4);
        assertThat(rejected)
                .failsWithin(Duration.ZERO)
                .withThrowableThat()
                .withCauseInstanceOf(CallNotPermittedException.class);
    }

    /** Gönderim fırlatırsa (şemanın kaydı, kayıt servisine bağlantı) hata future'dan döner; G/Ç hatası düşüştür. */
    @Test
    void aThrowingSendFailsTheFutureAndAnIoErrorCounts() {
        CompletableFuture<String> sent = circuit.send(() -> {
            throw new UncheckedIOException(new ConnectException("registry down"));
        });

        assertThat(sent).isCompletedExceptionally();
        assertThat(circuit.circuitBreaker().getMetrics().getNumberOfFailedCalls())
                .isOne();
    }

    /** Şemanın reddi ya da serileştirme hatası karşı tarafın yokluğu değil: başarı sayılır, devre açılmaz. */
    @Test
    void aRejectedSchemaDoesNotOpenTheCircuit() {
        for (int i = 0; i < 4; i++) {
            CompletableFuture<String> sent = circuit.send(() -> {
                throw new SerializationException("Incompatible artifact");
            });
            assertThat(sent).isCompletedExceptionally();
        }

        assertThat(circuit.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(circuit.circuitBreaker().getMetrics().getNumberOfFailedCalls())
                .isZero();
    }

    private CompletableFuture<String> failingWith(Throwable failure) {
        return circuit.send(() -> {
            sends.incrementAndGet();
            return CompletableFuture.failedFuture(failure);
        });
    }
}
