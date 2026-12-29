package com.reservation.membership.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class UuidV7Test {

    static final long MILLIS = 1_765_706_400_000L; // 2025-12-14T10:00:00Z

    @Test
    void hasVersion7AndRfc9562Variant() {
        UUID uuid = UuidV7.generate(MILLIS);

        assertThat(uuid.version()).isEqualTo(7);
        assertThat(uuid.variant()).isEqualTo(2); // 2 = RFC 4122/9562 ("10" bitleri)
    }

    @Test
    void carriesItsTimestamp() {
        assertThat(UuidV7.epochMillis(UuidV7.generate(MILLIS))).isEqualTo(MILLIS);
    }

    @Test
    void isOrderedByTime() {
        var ids = IntStream.range(0, 100)
                .mapToObj(i -> UuidV7.generate(MILLIS + i))
                .toList();

        assertThat(ids).isSortedAccordingTo(Comparator.naturalOrder());
    }

    @Test
    void sameMillisecondStillUnique() {
        assertThat(IntStream.range(0, 10_000).mapToObj(i -> UuidV7.generate(MILLIS)))
                .doesNotHaveDuplicates();
    }
}
