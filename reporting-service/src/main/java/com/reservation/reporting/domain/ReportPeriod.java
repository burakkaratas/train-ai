package com.reservation.reporting.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;

/**
 * Raporun zaman aralığı, {@code [from, to)} (ADR-0078, ADR-0081). En çok {@value #MAX_DAYS} gün: daha uzun aralık
 * raporu yığın işine çevirir; yıllık karşılaştırma iki istekle yapılır.
 */
public record ReportPeriod(Instant from, Instant to) {

    public static final int MAX_DAYS = 366;

    public ReportPeriod {
        if (!from.isBefore(to)) {
            throw new ValidationException("RPT-VAL-0001", from, to);
        }
        if (Duration.between(from, to).compareTo(Duration.ofDays(MAX_DAYS)) > 0) {
            throw new ValidationException("RPT-VAL-0002", MAX_DAYS);
        }
    }
}
