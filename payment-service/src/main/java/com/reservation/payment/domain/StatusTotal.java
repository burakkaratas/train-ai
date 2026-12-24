package com.reservation.payment.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Son değişikliği bir günde olan ödemelerin bir durumdaki sayısı ve tutar toplamı, para birimine göre ayrı (ADR-0087).
 * Okuma modelinin günlük mutabakatı bunu ClickHouse'takiyle karşılaştırır; kimlik ve kişisel veri taşımaz.
 */
public record StatusTotal(PaymentStatus status, String currency, long count, BigDecimal amount) {

    public StatusTotal {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(amount, "amount");
    }
}
