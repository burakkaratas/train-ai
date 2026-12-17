package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.NOW;
import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Zaman aralığı (ADR-0036): başlangıç dahil, bitiş hariç ({@code [)}); veritabanındaki {@code tstzrange} ile aynı. */
class TimeRangeTest {

    private static TimeRange hours(long from, long to) {
        return new TimeRange(NOW.plus(Duration.ofHours(from)), NOW.plus(Duration.ofHours(to)));
    }

    @Test
    void rangesThatShareTimeOverlap() {
        assertThat(hours(10, 12).overlaps(hours(11, 13))).isTrue();
        assertThat(hours(10, 12).overlaps(hours(9, 14))).as("içinde").isTrue();
        assertThat(hours(10, 12).overlaps(hours(10, 12))).as("aynı").isTrue();
    }

    /** 10-12 ile 12-14 kesişmez: biri bittiği anda öbürü başlar. Ardışık seanslar böyle. */
    @Test
    void adjacentRangesDoNotOverlap() {
        assertThat(hours(10, 12).overlaps(hours(12, 14))).isFalse();
        assertThat(hours(12, 14).overlaps(hours(10, 12))).isFalse();
        assertThat(hours(10, 12).overlaps(hours(13, 14))).isFalse();
    }

    @Test
    void anEmptyOrReversedRangeIsInvalid() {
        Instant at = NOW;
        assertInvalid(() -> new TimeRange(at, at), "INV-VAL-0024");
        assertInvalid(() -> new TimeRange(at, at.minusSeconds(1)), "INV-VAL-0024");
    }

    @Test
    void extendingMovesOnlyTheEnd() {
        assertThat(hours(10, 12).extendedBy(Duration.ofMinutes(30)))
                .isEqualTo(new TimeRange(NOW.plus(Duration.ofHours(10)), NOW.plus(Duration.ofMinutes(750))));
        assertThat(hours(10, 12).duration()).isEqualTo(Duration.ofHours(2));
    }
}
