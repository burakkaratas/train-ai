package com.reservation.payment.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Ödemeden olaya (ADR-0074): her sonuç bir tür; sürmekte olan ödeme yayınlanmaz. */
class PaymentEventMapperTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID EVENT_ID = UUID.randomUUID();
    static final PaymentSubject.Booking BOOKING = new PaymentSubject.Booking(UUID.randomUUID());
    static final Payment PENDING = Payment.pending(
            PaymentId.newId(NOW.toEpochMilli()),
            BOOKING,
            UUID.randomUUID(),
            UUID.randomUUID(),
            Money.of(new BigDecimal("480.00"), "TRY"),
            "card",
            null,
            NOW);

    @Test
    void theEventCarriesThePayment() {
        Payment declined = PENDING.declined("INSUFFICIENT_FUNDS", NOW.plusSeconds(1));

        PaymentEvent event = PaymentEventMapper.toEvent(declined, BOOKING, EVENT_ID, NOW.plusSeconds(2));

        assertThat(event.getEventId()).isEqualTo(EVENT_ID.toString());
        assertThat(event.getType()).isEqualTo(PaymentEventType.DECLINED);
        assertThat(event.getOccurredAt()).isEqualTo(NOW.plusSeconds(2));
        assertThat(event.getBookingId()).isEqualTo(BOOKING.bookingId().toString());
        assertThat(event.getPaymentId()).isEqualTo(PENDING.id().value().toString());
        assertThat(event.getDeclineReason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    /** Okuma modeli için (ADR-0082): sağlayıcı, iki haneli tutar ve para birimi, ödemenin sürümü. */
    @Test
    void theEventCarriesTheProviderTheAmountAndTheVersion() {
        Payment refunded = PENDING.captured("ref", NOW).refunded(NOW.plusSeconds(5));

        PaymentEvent event = PaymentEventMapper.toEvent(refunded, BOOKING, EVENT_ID, NOW);

        assertThat(event.getProviderId()).isEqualTo(PENDING.providerId().toString());
        assertThat(event.getAmount().getAmount()).isEqualTo(new BigDecimal("480.00"));
        assertThat(event.getAmount().getCurrency()).isEqualTo("TRY");
        assertThat(event.getVersion()).isEqualTo(3L);
        assertThat(PaymentEventMapper.toEvent(PENDING.declined("x", NOW), BOOKING, EVENT_ID, NOW)
                        .getVersion())
                .isEqualTo(2L);
    }

    @Test
    void theTypeFollowsTheStatus() {
        Payment captured = PENDING.captured("ref", NOW);

        assertThat(typeOf(captured)).isEqualTo(PaymentEventType.CAPTURED);
        assertThat(typeOf(captured.refunded(NOW))).isEqualTo(PaymentEventType.REFUNDED);
        assertThat(typeOf(PENDING.failed(NOW))).isEqualTo(PaymentEventType.FAILED);
        assertThat(PaymentEventMapper.toEvent(captured, BOOKING, EVENT_ID, NOW).getDeclineReason())
                .isNull();
        assertThat(PaymentStatus.values()).hasSize(5);
    }

    @Test
    void aPendingPaymentIsNotPublished() {
        assertThatThrownBy(() -> PaymentEventMapper.toEvent(PENDING, BOOKING, EVENT_ID, NOW))
                .isInstanceOf(SystemException.class);
    }

    private static PaymentEventType typeOf(Payment payment) {
        return PaymentEventMapper.toEvent(payment, BOOKING, EVENT_ID, NOW).getType();
    }

    /** Üyelik ücretinin sonucu (ADR-0104): dönem ve isteğin anahtarı döner; iadesi ve sürmekte olanı yayınlanmaz. */
    @Test
    void aMembershipFeeCarriesItsPeriodAndTheRequestKey() {
        PaymentSubject.MembershipPeriod period = new PaymentSubject.MembershipPeriod(UUID.randomUUID(), 2);
        Payment pending = Payment.pending(
                PaymentId.newId(NOW.toEpochMilli()),
                period,
                UUID.randomUUID(),
                UUID.randomUUID(),
                Money.of(new BigDecimal("149.90"), "TRY"),
                "card",
                "key-2",
                NOW);

        MembershipPaymentEvent declined = PaymentEventMapper.toEvent(pending.declined("x", NOW), period, EVENT_ID, NOW);

        assertThat(declined.getType()).isEqualTo(MembershipPaymentEventType.DECLINED);
        assertThat(declined.getDeclineReason()).isEqualTo("x");
        assertThat(declined.getMembershipId()).isEqualTo(period.membershipId().toString());
        assertThat(declined.getPeriod()).isEqualTo(2);
        assertThat(declined.getRequestKey()).isEqualTo("key-2");
        assertThat(declined.getPaymentId()).isEqualTo(pending.id().value().toString());
        assertThat(declined.getProviderId()).isEqualTo(pending.providerId().toString());
        assertThat(declined.getAmount()).isEqualTo(pending.amount().amount().setScale(2));
        assertThat(declined.getCurrency()).isEqualTo(pending.amount().currency().getCurrencyCode());
        assertThat(PaymentEventMapper.toEvent(pending.failed(NOW), period, EVENT_ID, NOW)
                        .getType())
                .isEqualTo(MembershipPaymentEventType.FAILED);
        Payment captured = pending.captured("ref", NOW);
        assertThat(PaymentEventMapper.toEvent(captured, period, EVENT_ID, NOW).getType())
                .isEqualTo(MembershipPaymentEventType.CAPTURED);
        Payment refunded = captured.refunded(NOW);
        assertThatThrownBy(() -> PaymentEventMapper.toEvent(refunded, period, EVENT_ID, NOW))
                .isInstanceOf(SystemException.class);
    }
}
