package com.reservation.reporting.domain;

import com.reservation.platform.error.ValidationException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Günlük raporların aralığı, {@code [from, to)}, UTC günleri (ADR-0083). {@link ReportPeriod}'un kuralları: boş olamaz,
 * en çok {@value ReportPeriod#MAX_DAYS} gün.
 */
public record DayRange(LocalDate from, LocalDate to) {

    public DayRange {
        if (!from.isBefore(to)) {
            throw new ValidationException("RPT-VAL-0001", from, to);
        }
        if (ChronoUnit.DAYS.between(from, to) > ReportPeriod.MAX_DAYS) {
            throw new ValidationException("RPT-VAL-0002", ReportPeriod.MAX_DAYS);
        }
    }
}
