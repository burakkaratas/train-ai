package com.reservation.payment.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** İş yalnızca use case'i çağırır; zamanlaması ve sonucu {@code StalePaymentIT}'te. */
class StalePaymentJobTest {

    @Test
    void theJobSettlesStalePayments() {
        AtomicInteger calls = new AtomicInteger();
        PaymentCommands commands = new PaymentCommands() {
            @Override
            public Payment pay(
                    UUID bookingId, UUID customerId, @Nullable UUID providerId, Money amount, String method) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Payment refund(PaymentId id) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int settleStalePayments() {
                return calls.incrementAndGet() == 1 ? 2 : 0;
            }

            @Override
            public int assignProvider(UUID bookingId, UUID providerId) {
                throw new UnsupportedOperationException();
            }
        };
        StalePaymentJob job = new StalePaymentJob(commands);

        job.settle();
        job.settle();

        assertThat(calls).hasValue(2);
    }
}
