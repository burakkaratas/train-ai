package com.reservation.payment.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.reservation.events.saga.PaymentCommand;
import com.reservation.events.saga.PaymentCommandType;
import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.domain.PaymentId;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Saga'nın komutlarından use case'e (ADR-0076); sözleşme testinin kapsamadığı durumlar. */
class PaymentCommandListenerTest {

    static final UUID PAYMENT = UUID.randomUUID();

    final PaymentRequests requests = mock(PaymentRequests.class);
    final PaymentCommands payments = mock(PaymentCommands.class);
    final PaymentCommandListener listener = new PaymentCommandListener(requests, payments);

    /** İade edilemeyen ödeme (alınmamış): uyarı yazılır, komut düşmez (yeniden deneme sonucu değiştirmez). */
    @Test
    void aRefundThatIsNotAllowedIsLoggedNotThrown() {
        when(payments.refund(any()))
                .thenThrow(new BusinessException(Reason.CONFLICT, "PAY-BUS-0003", PAYMENT.toString(), "DECLINED"));

        assertThatCode(() -> listener.on(command(PaymentCommandType.REFUND, PAYMENT.toString())))
                .doesNotThrowAnyException();
        verify(payments).refund(new PaymentId(PAYMENT));
    }

    /** Ayrıntısız CHARGE, ödemesiz REFUND (saga'nın hatası) ve tanınmayan tür (şema evrimi) atlanır. */
    @Test
    void commandsThatCannotBeAppliedAreSkipped() {
        listener.on(command(PaymentCommandType.CHARGE, null));
        listener.on(command(PaymentCommandType.REFUND, null));
        listener.on(command(PaymentCommandType.UNKNOWN, PAYMENT.toString()));

        verifyNoInteractions(requests, payments);
    }

    private static PaymentCommand command(PaymentCommandType type, @Nullable String paymentId) {
        return PaymentCommand.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setIssuedAt(Instant.parse("2026-12-22T10:00:00Z"))
                .setSagaId(UUID.randomUUID().toString())
                .setBookingId(UUID.randomUUID().toString())
                .setPaymentId(paymentId)
                .build();
    }
}
