package com.reservation.payment.adapter.out.messaging;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.events.payment.Money;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Ödemeden olaya (ADR-0074), elle (ADR-0071'in eşleme kararı). Olayın türü ödemenin durumundan; sağlayıcı, tutar ve
 * sürüm okuma modeli için (ADR-0082).
 */
final class PaymentEventMapper {

    /** Kayıt servisine kayıtlı şemanın tutar ölçeği (decimal(12, 2)); veritabanındaki sütunla aynı. */
    static final int AMOUNT_SCALE = 2;

    private PaymentEventMapper() {}

    static PaymentEvent toEvent(Payment payment, PaymentSubject.Booking booking, UUID eventId, Instant occurredAt) {
        return PaymentEvent.newBuilder()
                .setEventId(eventId.toString())
                .setType(type(payment.status()))
                .setOccurredAt(occurredAt)
                .setBookingId(booking.bookingId().toString())
                .setPaymentId(payment.id().value().toString())
                .setDeclineReason(payment.declineReason())
                .setProviderId(payment.providerId().toString())
                .setAmount(new Money(
                        payment.amount().amount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                        payment.amount().currency().getCurrencyCode()))
                .setVersion(payment.version())
                .build();
    }

    /** Üyelik döneminin ücreti (ADR-0104): sonuç, isteğin anahtarıyla döner; sağlayıcı ve tutar rapor için (ADR-0107). */
    static MembershipPaymentEvent toEvent(
            Payment payment, PaymentSubject.MembershipPeriod period, UUID eventId, Instant occurredAt) {
        return MembershipPaymentEvent.newBuilder()
                .setEventId(eventId.toString())
                .setType(membershipType(payment.status()))
                .setOccurredAt(occurredAt)
                .setMembershipId(period.membershipId().toString())
                .setPeriod(period.period())
                .setRequestKey(Objects.requireNonNull(payment.requestKey()))
                .setPaymentId(payment.id().value().toString())
                .setDeclineReason(payment.declineReason())
                .setProviderId(payment.providerId().toString())
                .setAmount(payment.amount().amount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY))
                .setCurrency(payment.amount().currency().getCurrencyCode())
                .build();
    }

    private static MembershipPaymentEventType membershipType(PaymentStatus status) {
        return switch (status) {
            case CAPTURED -> MembershipPaymentEventType.CAPTURED;
            case DECLINED -> MembershipPaymentEventType.DECLINED;
            case FAILED -> MembershipPaymentEventType.FAILED;
            // Üyelik ücretinin iadesi yok (ADR-0104); sonuçlanmamış ödeme yayınlanmaz.
            case REFUNDED, PENDING -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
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
