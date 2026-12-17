package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.Money;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;

/** {@code event_price} satırının fiyat kısmı; bölüm kodu haritanın anahtarı ({@code @MapKeyColumn}). */
@Embeddable
record PriceEmbeddable(BigDecimal amount, String currency) {

    static PriceEmbeddable from(Money money) {
        return new PriceEmbeddable(money.amount(), money.currency().getCurrencyCode());
    }

    Money toDomain() {
        return Money.of(amount, currency);
    }
}
