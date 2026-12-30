package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Üyeliğin bir döneminin alınan ücreti, olaydan (ADR-0107): plan gelirinin satırı ({@code fact_membership_payment}).
 *
 * @param period dönemin sırası, 1'den
 * @param occurredAt ücretin alındığı an; yeniden yayında da aynı
 * @param messageId olayın kimliği; yalnızca iz için
 */
public record MembershipFee(
        UUID paymentId,
        UUID membershipId,
        UUID providerId,
        int period,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        UUID messageId) {

    public MembershipFee {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(messageId, "messageId");
    }
}
