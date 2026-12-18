package com.reservation.booking.domain;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;

/**
 * Para: tutar ve para birimi. Tutarı booking hesaplamaz, inventory'nin teklifinden alır (ADR-0046); burada yalnızca
 * taşınır ve saklanır. Servisler arasında ortak bir sınıf yok: her servis kendi modelini tutar (ADR-0010).
 */
public record Money(BigDecimal amount, Currency currency) {

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }

    public static Money of(BigDecimal amount, String currency) {
        return new Money(amount, Currency.getInstance(currency));
    }
}
