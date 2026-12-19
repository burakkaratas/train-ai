package com.reservation.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.reservation.platform.error.SystemException;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class MonthlyPartitionsTest {

    private static final YearMonth JANUARY = YearMonth.of(2027, 1);

    /** UUIDv7: ilk 48 bit milisaniye, sonra sürüm (7), 12 bit rastgele, varyant (10), 62 bit rastgele. */
    private static UUID v7(Instant at, long randomA, long randomB) {
        long msb = (at.toEpochMilli() << 16) | 0x7000L | (randomA & 0x0FFFL);
        long lsb = 0x8000_0000_0000_0000L | (randomB & 0x3FFF_FFFF_FFFF_FFFFL);
        return new UUID(msb, lsb);
    }

    @Test
    void theLowerBoundIsTheSmallestVersion7IdOfTheFirstMillisecond() {
        UUID bound = MonthlyPartitions.lowerBound(JANUARY);

        assertThat(bound.version()).isEqualTo(7);
        assertThat(bound.variant()).isEqualTo(2);
        assertThat(bound).isEqualTo(v7(Instant.parse("2027-01-01T00:00:00Z"), 0, 0));
    }

    /**
     * PostgreSQL UUID'leri bayt bayt, işaretsiz karşılaştırır; Java'nın {@code UUID.compareTo}'su işaretli. Sıra bu
     * yüzden metin biçiminden denetlenir: küçük harf onaltılık metin bayt sırasıyla aynı sıralanır.
     */
    @Test
    void everyIdOfTheMonthIsAtOrAboveTheBoundAndEveryEarlierIdIsBelow() {
        String bound = MonthlyPartitions.lowerBound(JANUARY).toString();
        String lastOfDecember =
                v7(Instant.parse("2026-12-31T23:59:59.999Z"), -1, -1).toString();
        String firstOfJanuary = v7(Instant.parse("2027-01-01T00:00:00Z"), 0, 0).toString();
        String laterInJanuary =
                v7(Instant.parse("2027-01-31T23:59:59.999Z"), -1, -1).toString();
        String february = MonthlyPartitions.lowerBound(JANUARY.plusMonths(1)).toString();

        assertThat(lastOfDecember).isLessThan(bound);
        assertThat(firstOfJanuary).isGreaterThanOrEqualTo(bound);
        assertThat(laterInJanuary).isGreaterThan(bound).isLessThan(february);
    }

    @Test
    void thePartitionIsNamedAfterItsMonth() {
        assertThat(MonthlyPartitions.partitionName("booking", JANUARY)).isEqualTo("booking_2027_01");
        assertThat(MonthlyPartitions.partitionName("booking", YearMonth.of(2027, 11)))
                .isEqualTo("booking_2027_11");
    }

    /** Ad DDL'e metin olarak girer: tırnak, boşluk ya da büyük harf reddedilir. */
    @Test
    void aTableNameThatIsNotAPlainIdentifierIsRejected() {
        Clock clock = Clock.systemUTC();
        DataSource owner = mock(DataSource.class);

        assertThatThrownBy(() -> new MonthlyPartitions(owner, "booking", Map.of("booking; drop table x", 3), clock))
                .isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> new MonthlyPartitions(owner, "Booking", Map.of("booking", 3), clock))
                .isInstanceOf(SystemException.class);
    }
}
