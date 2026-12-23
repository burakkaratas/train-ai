package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ReportPeriodTest {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void theLongestPeriodIs366Days() {
        Instant to = FROM.plus(Duration.ofDays(366));

        assertThat(new ReportPeriod(FROM, to).to()).isEqualTo(to);
    }

    @Test
    void aMillisecondMoreIsTooLong() {
        Instant to = FROM.plus(Duration.ofDays(366)).plusMillis(1);

        assertThatThrownBy(() -> new ReportPeriod(FROM, to))
                .isInstanceOfSatisfying(ValidationException.class, rejected -> {
                    assertThat(rejected.code()).isEqualTo("RPT-VAL-0002");
                    assertThat(rejected.args()).containsExactly(366);
                });
    }

    @Test
    void theStartMustBeBeforeTheEnd() {
        assertThatThrownBy(() -> new ReportPeriod(FROM, FROM))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo("RPT-VAL-0001"));
        assertThatThrownBy(() -> new ReportPeriod(FROM, FROM.minusMillis(1)))
                .isInstanceOfSatisfying(ValidationException.class, rejected -> {
                    assertThat(rejected.code()).isEqualTo("RPT-VAL-0001");
                    assertThat(rejected.args()).containsExactly(FROM, FROM.minusMillis(1));
                });
    }

    @Test
    void aMillisecondIsAPeriod() {
        assertThat(new ReportPeriod(FROM, FROM.plusMillis(1)).from()).isEqualTo(FROM);
    }
}
