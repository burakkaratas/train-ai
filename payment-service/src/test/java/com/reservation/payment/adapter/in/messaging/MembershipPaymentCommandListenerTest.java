package com.reservation.payment.adapter.in.messaging;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.reservation.events.membership.MembershipPaymentCommand;
import com.reservation.events.membership.MembershipPaymentCommandType;
import com.reservation.events.membership.Money;
import com.reservation.payment.application.port.in.PaymentRequests;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** membership'in komutundan use case'e (ADR-0104); CHARGE sözleşme testinde. */
class MembershipPaymentCommandListenerTest {

    /** Tanınmayan tür (şema evrimi) para aldırmaz. */
    @Test
    void anUnknownCommandIsSkipped() {
        PaymentRequests requests = mock(PaymentRequests.class);
        String id = UUID.randomUUID().toString();

        new MembershipPaymentCommandListener(requests)
                .on(new MembershipPaymentCommand(
                        id,
                        MembershipPaymentCommandType.UNKNOWN,
                        Instant.parse("2026-12-29T10:00:00Z"),
                        id,
                        1,
                        id,
                        id,
                        new Money(new BigDecimal("10.00"), "TRY"),
                        "card",
                        "key"));

        verifyNoInteractions(requests);
    }
}
