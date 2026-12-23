package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.payment.Money;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** payment olayından değişikliğe (ADR-0082): sağlayıcı ve tutar zorunlu, tanınmayan tür atlanır. */
class PaymentEventMapperTest {

    static final Instant AT = Instant.parse("2026-12-21T10:01:00Z");
    static final UUID PAYMENT = UUID.fromString("0193f0a0-0000-7000-8000-000000000093");
    static final UUID BOOKING = UUID.fromString("0193f0a0-0000-7000-8000-0000000000b3");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final UUID MESSAGE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000e5");

    @Test
    void theEventBecomesAPaymentChange() {
        PaymentChange change = PaymentEventMapper.change(event(PaymentEventType.DECLINED)
                .setDeclineReason("INSUFFICIENT_FUNDS")
                .build());

        assertThat(change)
                .isEqualTo(new PaymentChange(
                        PAYMENT,
                        BOOKING,
                        PROVIDER,
                        PaymentOutcome.DECLINED,
                        new BigDecimal("480.00"),
                        "TRY",
                        "INSUFFICIENT_FUNDS",
                        AT,
                        2,
                        MESSAGE));
    }

    @Test
    void theTypeIsTheOutcome() {
        assertThat(outcomeOf(PaymentEventType.CAPTURED)).isEqualTo(PaymentOutcome.CAPTURED);
        assertThat(outcomeOf(PaymentEventType.DECLINED)).isEqualTo(PaymentOutcome.DECLINED);
        assertThat(outcomeOf(PaymentEventType.FAILED)).isEqualTo(PaymentOutcome.FAILED);
        assertThat(outcomeOf(PaymentEventType.REFUNDED)).isEqualTo(PaymentOutcome.REFUNDED);
        assertThat(PaymentEventMapper.change(event(PaymentEventType.UNKNOWN).build()))
                .isNull();
    }

    /** step-14.5'ten önceki olay sağlayıcısız ve tutarsız: kapsamlanamaz, toplanamaz ({@code RPT-SYS-0001}). */
    @Test
    void anEventWithoutTheProviderOrTheAmountCannotBeWritten() {
        assertMissing(event(PaymentEventType.CAPTURED).setProviderId(null).build(), "providerId");
        assertMissing(event(PaymentEventType.CAPTURED).setAmount(null).build(), "amount");
    }

    private static void assertMissing(PaymentEvent event, String field) {
        assertThatThrownBy(() -> PaymentEventMapper.change(event)).isInstanceOfSatisfying(SystemException.class, e -> {
            assertThat(e.code()).isEqualTo("RPT-SYS-0001");
            assertThat(e.args()).first().isEqualTo(field);
        });
    }

    private static PaymentOutcome outcomeOf(PaymentEventType type) {
        PaymentChange change = PaymentEventMapper.change(event(type).build());
        assertThat(change).isNotNull();
        return change.outcome();
    }

    static PaymentEvent.Builder event(PaymentEventType type) {
        return PaymentEvent.newBuilder()
                .setEventId(MESSAGE.toString())
                .setType(type)
                .setOccurredAt(AT)
                .setBookingId(BOOKING.toString())
                .setPaymentId(PAYMENT.toString())
                .setProviderId(PROVIDER.toString())
                .setAmount(new Money(new BigDecimal("480.00"), "TRY"))
                .setVersion(2);
    }
}
