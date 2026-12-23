package com.reservation.reporting.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Günlük net gelir (ADR-0083): gün ve para birimi başına; para birimleri toplanmaz. Satırı olmayan gün gelirsizdir.
 *
 * @param asOf verinin ödemeler için hangi ana kadar olduğu; hiç ödeme yazılmadıysa {@code null}
 */
public record RevenueReport(List<Day> days, @Nullable Instant asOf) {

    public RevenueReport {
        days = List.copyOf(days);
    }

    /**
     * Bir gün ve para biriminin geliri.
     *
     * @param net alınan eksi iade edilen
     * @param captured alınan ödeme sayısı
     * @param refunded iade sayısı
     */
    public record Day(LocalDate day, String currency, BigDecimal net, long captured, long refunded) {

        public Day {
            Objects.requireNonNull(day, "day");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(net, "net");
        }
    }
}
