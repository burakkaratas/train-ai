package com.reservation.platform.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.simple.JdbcClient;

class RetentionPurgeTest {

    /** Yıl Türkiye saatiyle döner: 31 Aralık 21:00 UTC, 1 Ocak 00:00. */
    @ParameterizedTest
    @CsvSource({
        "2036-12-31T20:59:59Z, 10, 2025-12-31T21:00:00Z",
        "2036-12-31T21:00:00Z, 10, 2026-12-31T21:00:00Z",
        "2037-12-31T20:59:59Z, 10, 2026-12-31T21:00:00Z",
        "2030-06-15T12:00:00Z, 3, 2026-12-31T21:00:00Z"
    })
    void thePeriodStartsAtTheEndOfTheCalendarYear(Instant now, int years, Instant cutoff) {
        assertThat(RetentionPurge.cutoff(now, years)).isEqualTo(cutoff);
    }

    @Test
    void nothingIsTouchedWhileDisabled() {
        JdbcClient jdbc = mock();
        var rule = new RetentionRule("thing", RetentionPeriod.BUSINESS_RECORD, "delete from thing");

        int purged = new RetentionPurge(
                        jdbc, new RetentionProperties(false, 10, 3, LocalTime.NOON), List.of(rule), Clock.systemUTC())
                .purge();

        assertThat(purged).isZero();
        verifyNoInteractions(jdbc);
    }

    /** Yazım hatası (10 yerine 1) kaydı silmez, uygulamayı açtırmaz. */
    @Test
    void periodsBelowTheLegalMinimumAreRejected() {
        assertThatCode(() -> new RetentionProperties(true, 10, 3, LocalTime.NOON))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> new RetentionProperties(true, 9, 3, LocalTime.NOON))
                .isInstanceOfSatisfying(SystemException.class, invalid -> {
                    assertThat(invalid.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID);
                    assertThat(invalid.args()).contains("reservation.retention.business-record-years");
                });
        assertThatThrownBy(() -> new RetentionProperties(true, 10, 2, LocalTime.NOON))
                .isInstanceOfSatisfying(SystemException.class, invalid -> {
                    assertThat(invalid.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID);
                    assertThat(invalid.args()).contains("reservation.retention.deletion-request-years");
                });
    }
}
