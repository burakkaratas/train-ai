package com.reservation.payment.adapter.out.messaging;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.time.Instant;
import java.util.UUID;

/** Ödemeden olaya (ADR-0074), elle (ADR-0071'in eşleme kararı). Olayın türü ödemenin durumundan. */
final class PaymentEventMapper {

    private PaymentEventMapper() {}

    static PaymentEvent toEvent(Payment payment, UUID eventId, Instant occurredAt) {
        return PaymentEvent.newBuilder()
                .setEventId(eventId.toString())
                .setType(type(payment.status()))
                .setOccurredAt(occurredAt)
                .setBookingId(payment.bookingId().toString())
                .setPaymentId(payment.id().value().toString())
                .setDeclineReason(payment.declineReason())
                .build();
    }

    private static PaymentEventType type(PaymentStatus status) {
        return switch (status) {
            case CAPTURED -> PaymentEventType.CAPTURED;
            case DECLINED -> PaymentEventType.DECLINED;
            case FAILED -> PaymentEventType.FAILED;
            case REFUNDED -> PaymentEventType.REFUNDED;
            // Use case yalnızca sonuçlanmış ödemeyi yayınlar: buraya gelmek bir programlama hatası.
            case PENDING -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }
}
