package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Ödemenin bir sonucu, olaydan (ADR-0082): gelirin ve ret nedenlerinin satırı ({@code fact_payment}).
 *
 * @param amount ödemenin tutarı, her sonuçta pozitif
 * @param declineReason sağlayıcının ret nedeni; yalnızca {@link PaymentOutcome#DECLINED}'da
 * @param occurredAt ödemenin durumunun değiştiği an; yeniden yayında da aynı
 * @param version ödemenin sürümü: aynı durum değişikliği kaç kez yayınlanırsa yayınlansın bir satır
 * @param messageId olayın kimliği; yalnızca iz için
 */
public record PaymentChange(
        UUID paymentId,
        UUID bookingId,
        UUID providerId,
        PaymentOutcome outcome,
        BigDecimal amount,
        String currency,
        @Nullable String declineReason,
        Instant occurredAt,
        long version,
        UUID messageId) {

    public PaymentChange {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(messageId, "messageId");
    }

    /** Gelire katkısı: alınan para artı, iade eksi; reddedilen ve alınamayan ödeme sıfır. */
    public BigDecimal signedAmount() {
        return switch (outcome) {
            case CAPTURED -> amount;
            case REFUNDED -> amount.negate();
            case DECLINED, FAILED -> BigDecimal.ZERO.setScale(amount.scale());
        };
    }
}
