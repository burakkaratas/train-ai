package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * Para: tutar ve para birimi. Tutar {@link BigDecimal}: {@code double} 0,1'i tam tutamaz ({@code 0.1 + 0.2 != 0.3}).
 *
 * <p>Tutar sıfır olabilir (ücretsiz etkinlik), negatif olamaz. Kuruş hanesi para biriminin hanesini geçemez
 * ({@code TRY} 2, {@code JPY} 0): {@code 10.001 TRY} geçersizdir, {@code 10.5 TRY} {@code 10.50} olarak saklanır. En
 * büyük tutar tablodaki sütuna sığar ({@code numeric(12, 2)}).
 */
public record Money(BigDecimal amount, Currency currency) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal LIMIT = new BigDecimal("10000000000");

    public Money {
        Objects.requireNonNull(currency, "currency");
        int digits = Math.max(currency.getDefaultFractionDigits(), 0);
        if (amount.signum() < 0
                || amount.compareTo(LIMIT) >= 0
                || amount.stripTrailingZeros().scale() > digits) {
            throw new ValidationException("INV-VAL-0014", amount.toPlainString());
        }
        amount = amount.setScale(digits);
    }

    /** Para birimi ISO 4217 kodundan ({@code TRY}); bilinmeyen kod 400. */
    public static Money of(BigDecimal amount, String currency) {
        Currency known;
        try {
            known = Currency.getInstance(currency);
        } catch (IllegalArgumentException unknown) {
            throw new ValidationException("INV-VAL-0016", currency);
        }
        return new Money(amount, known);
    }

    /** İki tutarın toplamı; para birimleri aynı olmalı ({@code INV-VAL-0015}): bir satışın fiyatı tek para birimidir. */
    public Money plus(Money other) {
        if (!currency.equals(other.currency)) {
            throw new ValidationException("INV-VAL-0015");
        }
        return new Money(amount.add(other.amount), currency);
    }

    /**
     * Yüzde indirimli tutar (ADR-0105), para biriminin kuruşuna yarım yukarı yuvarlanır. Toplama bir kez uygulanır:
     * slot başına yuvarlamak dört slotta dört yuvarlama farkı toplardı.
     */
    public Money discountedBy(int percent) {
        int digits = Math.max(currency.getDefaultFractionDigits(), 0);
        return new Money(
                amount.multiply(BigDecimal.valueOf(100L - percent)).divide(HUNDRED, digits, RoundingMode.HALF_UP),
                currency);
    }

    /** Tutarın {@code count} katı: bölüm fiyatı × adet. */
    public Money times(int count) {
        return new Money(amount.multiply(BigDecimal.valueOf(count)), currency);
    }
}
