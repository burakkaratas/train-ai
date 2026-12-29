package com.reservation.membership.domain;

import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;

/**
 * Planın dönemlik ücreti: sıfırdan büyük tutar ve ISO 4217 para birimi.
 *
 * <p>Sıfır geçersiz: payment sıfır tutarlı ödeme almaz, ücretsiz plan yok (ADR-0103). Kuruş hanesi para biriminin
 * hanesini geçemez ({@code TRY} 2, {@code JPY} 0) ve tutar o haneyle saklanır ({@code 10.5 TRY} → {@code 10.50}); böylece
 * iki ücret {@code equals} ile karşılaştırılabilir. En büyük tutar tablodaki sütuna sığar ({@code numeric(12, 2)}).
 */
public record Money(BigDecimal amount, Currency currency) {

    private static final BigDecimal LIMIT = new BigDecimal("10000000000");

    public Money {
        Objects.requireNonNull(currency, "currency");
        int digits = Math.clamp(currency.getDefaultFractionDigits(), 0, 2);
        if (amount.signum() <= 0
                || amount.compareTo(LIMIT) >= 0
                || amount.stripTrailingZeros().scale() > digits) {
            throw new ValidationException("MBR-VAL-0001", amount.toPlainString());
        }
        amount = amount.setScale(digits);
    }

    /** Para birimi ISO 4217 kodundan ({@code TRY}); bilinmeyen kod 400. */
    public static Money of(BigDecimal amount, String currency) {
        Currency known;
        try {
            known = Currency.getInstance(currency);
        } catch (IllegalArgumentException unknown) {
            throw new ValidationException("MBR-VAL-0002", currency);
        }
        return new Money(amount, known);
    }
}
