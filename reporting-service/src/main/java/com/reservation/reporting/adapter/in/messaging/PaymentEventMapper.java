package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.payment.Money;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * payment olayından değişikliğe (ADR-0082), elle (ADR-0071). Sağlayıcı ve tutar step-14.5'te olaya eklendi (varsayılanı
 * {@code null}): onlarsız olay kapsamlanamaz ve toplanamaz, DLT'ye gider ({@code RPT-SYS-0001}).
 */
final class PaymentEventMapper {

    private PaymentEventMapper() {}

    /** Tanınmayan türde ({@code UNKNOWN}) {@code null}. */
    static @Nullable PaymentChange change(PaymentEvent event) {
        PaymentOutcome outcome = outcome(event);
        if (outcome == null) {
            return null;
        }
        String provider = event.getProviderId();
        if (provider == null) {
            throw EventBatch.missing("providerId");
        }
        Money amount = event.getAmount();
        if (amount == null) {
            throw EventBatch.missing("amount");
        }
        return new PaymentChange(
                UUID.fromString(event.getPaymentId()),
                UUID.fromString(event.getBookingId()),
                UUID.fromString(provider),
                outcome,
                amount.getAmount(),
                amount.getCurrency(),
                event.getDeclineReason(),
                event.getOccurredAt(),
                event.getVersion(),
                UUID.fromString(event.getEventId()));
    }

    private static @Nullable PaymentOutcome outcome(PaymentEvent event) {
        return switch (event.getType()) {
            case CAPTURED -> PaymentOutcome.CAPTURED;
            case DECLINED -> PaymentOutcome.DECLINED;
            case FAILED -> PaymentOutcome.FAILED;
            case REFUNDED -> PaymentOutcome.REFUNDED;
            case UNKNOWN -> null;
        };
    }
}
