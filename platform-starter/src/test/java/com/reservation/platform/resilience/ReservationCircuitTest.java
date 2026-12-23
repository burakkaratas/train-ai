package com.reservation.platform.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Servislere açık devre (ADR-0077): hata ve sonuç devrenin yüklemleriyle sayılır, açık devre çağrıyı denemez ve
 * {@code PLT-API-0004}'ü bekleme süresiyle atar.
 */
class ReservationCircuitTest {

    static final CircuitBreakerSettings SETTINGS = new CircuitBreakerSettings(4, 4, 50, Duration.ofSeconds(7), 1);

    final ReservationCircuitBreakers breakers = ReservationCircuitBreakers.noop();
    final ReservationCircuit circuit = breakers.circuit(
            "inventory-service", SETTINGS, IOException.class::isInstance, result -> "bad".equals(result));

    @Test
    void failedResultsOpenTheCircuitAndTheNextCallIsNotTried() throws Exception {
        circuit.execute(() -> "bad");
        circuit.execute(() -> "bad");
        circuit.execute(() -> "good");
        assertThat(circuit.state()).isEqualTo("closed");
        circuit.execute(() -> "good");

        assertThat(circuit.state()).isEqualTo("open");
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> circuit.execute(calls::incrementAndGet))
                .isInstanceOfSatisfying(ApiCallException.class, open -> {
                    assertThat(open.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE);
                    assertThat(open.retryAfter()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(open.isUnavailable()).isTrue();
                });
        assertThat(calls).hasValue(0);
    }

    /** Yüklemin tanıdığı hata düşüş, başkası başarı; ikisi de çağırana olduğu gibi gider. */
    @Test
    void onlyRecognisedFailuresCount() {
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> circuit.execute(() -> {
                        throw new IllegalStateException("servisin kararı");
                    }))
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(circuit.state()).isEqualTo("closed");

        // Pencere son dört çağrı: iki başarı, iki düşüş; oran %50, devre açılır.
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> circuit.execute(() -> {
                        throw new IOException("bağlantı reddedildi");
                    }))
                    .isInstanceOf(IOException.class);
        }
        assertThat(circuit.state()).isEqualTo("open");
    }

    @Test
    void theResultIsReturnedAndResetClosesTheCircuit() throws Exception {
        assertThat(circuit.execute(() -> "good")).isEqualTo("good");
        for (int i = 0; i < 3; i++) {
            circuit.execute(() -> "bad");
        }
        assertThat(circuit.state()).isEqualTo("open");

        circuit.reset();

        assertThat(circuit.state()).isEqualTo("closed");
        assertThat(circuit.waitInOpenState()).isEqualTo(Duration.ofSeconds(7));
    }

    /** Bir ad, bir devre: ikinci kurulum aynı devreyi döner. */
    @Test
    void aNameIsOneCircuit() throws Exception {
        for (int i = 0; i < 4; i++) {
            circuit.execute(() -> "bad");
        }

        ReservationCircuit again = breakers.circuit("inventory-service", SETTINGS, _ -> false, _ -> false);

        assertThat(again.state()).isEqualTo("open");
    }
}
