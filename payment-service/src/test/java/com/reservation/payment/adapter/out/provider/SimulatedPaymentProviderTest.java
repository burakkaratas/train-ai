package com.reservation.payment.adapter.out.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.payment.application.port.out.PaymentProvider.Captured;
import com.reservation.payment.application.port.out.PaymentProvider.Declined;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentId;
import com.reservation.platform.error.ApiCallException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SimulatedPaymentProviderTest {

    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");

    final SimulatedPaymentProvider provider =
            new SimulatedPaymentProvider(new SimulatedProviderProperties(Duration.ZERO));

    @Test
    void aCardIsCaptured() {
        PaymentId id = new PaymentId(UUID.randomUUID());

        assertThat(provider.charge(id, PRICE, "card")).isEqualTo(new Captured("sim_" + id.value()));
    }

    @Test
    void testCardsAreDeclined() {
        assertThat(provider.charge(newId(), PRICE, "card-declined")).isEqualTo(new Declined("CARD_DECLINED"));
        assertThat(provider.charge(newId(), PRICE, "card-insufficient")).isEqualTo(new Declined("INSUFFICIENT_FUNDS"));
    }

    @Test
    void anUnavailableCardCannotReachTheProvider() {
        assertThatThrownBy(() -> provider.charge(newId(), PRICE, "card-unavailable"))
                .isInstanceOfSatisfying(
                        ApiCallException.class, e -> assertThat(e.code()).isEqualTo("PAY-API-0001"));
    }

    /** Sağlayıcı ödeme kimliğini tekrarlanabilirlik anahtarı sayar: aynı kimlik aynı işlemi alır. */
    @Test
    void theSamePaymentIsChargedOnce() {
        PaymentId id = newId();
        var first = provider.charge(id, PRICE, "card-declined");

        assertThat(provider.charge(id, PRICE, "card")).isEqualTo(first);
    }

    /** Sağlayıcı gördüğü işlemi söyler; görmediğini bilmez. */
    @Test
    void theProviderTellsTheResultOfAPaymentItSaw() {
        PaymentId captured = newId();
        PaymentId declined = newId();
        provider.charge(captured, PRICE, "card");
        provider.charge(declined, PRICE, "card-declined");

        assertThat(provider.lookup(captured)).contains(new Captured("sim_" + captured.value()));
        assertThat(provider.lookup(declined)).contains(new Declined("CARD_DECLINED"));
        assertThat(provider.lookup(newId())).isEmpty();
    }

    @Test
    void theLatencyIsWaited() {
        var slow = new SimulatedPaymentProvider(new SimulatedProviderProperties(Duration.ofMillis(50)));
        long start = System.nanoTime();

        slow.charge(newId(), PRICE, "card");
        slow.refund("sim_1", PRICE);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(100));
    }

    private static PaymentId newId() {
        return new PaymentId(UUID.randomUUID());
    }
}
