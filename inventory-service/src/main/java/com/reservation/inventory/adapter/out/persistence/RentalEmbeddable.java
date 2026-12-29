package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.RentalTerms;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * {@code resource} satırının kiralama sütunları (ADR-0037). Beşi birlikte boşsa Hibernate alanı {@code null} okur:
 * kaynak doğrudan kiralanmaz.
 */
@Embeddable
record RentalEmbeddable(
        @Column(name = "rental_hourly_amount") BigDecimal hourlyAmount,
        @Column(name = "rental_currency") String currency,
        @Column(name = "rental_increment_minutes") int incrementMinutes,
        @Column(name = "rental_min_minutes") int minMinutes,
        @Column(name = "rental_max_minutes") int maxMinutes,
        @Column(name = "rental_horizon_days") @Nullable Integer horizonDays) {

    static RentalEmbeddable from(RentalTerms terms) {
        return new RentalEmbeddable(
                terms.hourlyPrice().amount(),
                terms.hourlyPrice().currency().getCurrencyCode(),
                (int) terms.increment().toMinutes(),
                (int) terms.minimum().toMinutes(),
                (int) terms.maximum().toMinutes(),
                terms.horizon() == null ? null : (int) terms.horizon().toDays());
    }

    RentalTerms toDomain() {
        return new RentalTerms(
                Money.of(hourlyAmount, currency),
                Duration.ofMinutes(incrementMinutes),
                Duration.ofMinutes(minMinutes),
                Duration.ofMinutes(maxMinutes),
                horizonDays == null ? null : Duration.ofDays(horizonDays));
    }
}
