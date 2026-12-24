package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Bir günün bir durumdaki kayıtlarının sayısı ve tutar toplamı, para birimine göre ayrı (ADR-0087). Mutabakat sahibin
 * toplamını okuma modelininkiyle karşılaştırır. Durum adı iki tarafta aynı (booking'in ve payment'ın durumları).
 */
public record DailyTotal(String status, String currency, long count, BigDecimal amount) {

    public DailyTotal {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(amount, "amount");
    }
}
