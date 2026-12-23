package com.reservation.payment.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Ödemeden olaya (ADR-0074): her sonuç bir tür; sürmekte olan ödeme yayınlanmaz. */
class PaymentEventMapperTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID EVENT_ID = UUID.randomUUID();
    static final Payment PENDING = Payment.pending(
            PaymentId.newId(NOW.toEpochMilli()),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            Money.of(new BigDecimal("480.00"), "TRY"),
            "card",
            NOW);

    @Test
    void theEventCarriesThePayment() {
        Payment declined = PENDING.declined("INSUFFICIENT_FUNDS", NOW.plusSeconds(1));

        PaymentEvent event = PaymentEventMapper.toEvent(declined, EVENT_ID, NOW.plusSeconds(2));

        assertThat(event.getEventId()).isEqualTo(EVENT_ID.toString());
        assertThat(event.getType()).isEqualTo(PaymentEventType.DECLINED);
        assertThat(event.getOccurredAt()).isEqualTo(NOW.plusSeconds(2));
        assertThat(event.getBookingId()).isEqualTo(PENDING.bookingId().toString());
        assertThat(event.getPaymentId()).isEqualTo(PENDING.id().value().toString());
        assertThat(event.getDeclineReason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    /** Okuma modeli için (ADR-0082): sağlayıcı, iki haneli tutar ve para birimi, ödemenin sürümü. */
    @Test
    void theEventCarriesTheProviderTheAmountAndTheVersion() {
        Payment refunded = PENDING.captured("ref", NOW).refunded(NOW.plusSeconds(5));

        PaymentEvent event = PaymentEventMapper.toEvent(refunded, EVENT_ID, NOW);

        assertThat(event.getProviderId()).isEqualTo(PENDING.providerId().toString());
        assertThat(event.getAmount().getAmount()).isEqualTo(new BigDecimal("480.00"));
        assertThat(event.getAmount().getCurrency()).isEqualTo("TRY");
        assertThat(event.getVersion()).isEqualTo(3L);
        assertThat(PaymentEventMapper.toEvent(PENDING.declined("x", NOW), EVENT_ID, NOW)
                        .getVersion())
                .isEqualTo(2L);
    }

    @Test
    void theTypeFollowsTheStatus() {
        Payment captured = PENDING.captured("ref", NOW);

        assertThat(typeOf(captured)).isEqualTo(PaymentEventType.CAPTURED);
        assertThat(typeOf(captured.refunded(NOW))).isEqualTo(PaymentEventType.REFUNDED);
        assertThat(typeOf(PENDING.failed(NOW))).isEqualTo(PaymentEventType.FAILED);
        assertThat(PaymentEventMapper.toEvent(captured, EVENT_ID, NOW).getDeclineReason())
                .isNull();
        assertThat(PaymentStatus.values()).hasSize(5);
    }

    @Test
    void aPendingPaymentIsNotPublished() {
        assertThatThrownBy(() -> PaymentEventMapper.toEvent(PENDING, EVENT_ID, NOW))
                .isInstanceOf(SystemException.class);
    }

    private static PaymentEventType typeOf(Payment payment) {
        return PaymentEventMapper.toEvent(payment, EVENT_ID, NOW).getType();
    }
}
