package com.reservation.payment.adapter.in.web;

import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir ödeme (ADR-0047), güncel durumuyla.
 *
 * @param declineReason reddedildiyse sağlayıcının nedeni
 */
record PaymentResponse(
        UUID id,
        UUID bookingId,
        UUID customerId,

        @Schema(
                description = "Rezervasyonun sağlayıcısı (ADR-0057); ödeme sağlayıcısı değil. Eski ödemede"
                        + " doldurulana kadar yok.")
        @Nullable
        UUID providerId,

        AmountResponse amount,
        String method,
        PaymentStatus status,

        @Schema(description = "Reddin nedeni: yalnızca DECLINED", example = "INSUFFICIENT_FUNDS") @Nullable
        String declineReason,

        Instant createdAt,
        Instant updatedAt) {

    static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.id().value(),
                payment.bookingId(),
                payment.customerId(),
                payment.providerId(),
                AmountResponse.from(payment.amount()),
                payment.method(),
                payment.status(),
                payment.declineReason(),
                payment.createdAt(),
                payment.updatedAt());
    }
}
