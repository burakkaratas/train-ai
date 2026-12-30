package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Günlük plan geliri (ADR-0107): alınan üyelik ücretleri, gün ve para birimi başına. {@link RevenueReport}'tan ayrı: rezervasyon
 * geliri değil, iadesi yok.
 *
 * @param asOf verinin üyelik ücretleri için hangi ana kadar olduğu
 */
public record MembershipRevenue(List<Day> days, @Nullable Instant asOf) {

    public MembershipRevenue {
        days = List.copyOf(days);
    }

    /**
     * Bir günün bir para birimindeki toplamı.
     *
     * @param amount alınan ücretlerin toplamı
     * @param payments alınan ücret sayısı
     */
    public record Day(LocalDate day, String currency, BigDecimal amount, long payments) {

        public Day {
            Objects.requireNonNull(day, "day");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(amount, "amount");
        }
    }
}
