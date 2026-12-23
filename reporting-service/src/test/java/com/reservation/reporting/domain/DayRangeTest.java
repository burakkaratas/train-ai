package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Gün aralığı {@code [from, to)}, {@link ReportPeriod}'un sınırlarıyla (ADR-0083). */
class DayRangeTest {

    private static final LocalDate FROM = LocalDate.parse("2026-01-01");

    @Test
    void theLongestRangeIs366Days() {
        assertThat(new DayRange(FROM, FROM.plusDays(366)).to()).isEqualTo(FROM.plusDays(366));
    }

    @Test
    void aDayMoreIsTooLong() {
        assertThatThrownBy(() -> new DayRange(FROM, FROM.plusDays(367)))
                .isInstanceOfSatisfying(ValidationException.class, rejected -> {
                    assertThat(rejected.code()).isEqualTo("RPT-VAL-0002");
                    assertThat(rejected.args()).containsExactly(366);
                });
    }

    @Test
    void theFirstDayMustBeBeforeTheLast() {
        assertThatThrownBy(() -> new DayRange(FROM, FROM))
                .isInstanceOfSatisfying(ValidationException.class, rejected -> {
                    assertThat(rejected.code()).isEqualTo("RPT-VAL-0001");
                    assertThat(rejected.args()).containsExactly(FROM, FROM);
                });
    }

    @Test
    void oneDayIsARange() {
        assertThat(new DayRange(FROM, FROM.plusDays(1)).from()).isEqualTo(FROM);
    }
}
