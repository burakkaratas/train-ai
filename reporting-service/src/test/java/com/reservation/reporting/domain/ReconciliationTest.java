package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.reservation.reporting.domain.Reconciliation.Difference;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mutabakatın karşılaştırması (ADR-0087): durum ve para birimi başına sayı ve tutar; eksik grup sıfır sayılır. */
class ReconciliationTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 23);

    @Test
    void equalTotalsMatchWhateverTheScaleOrOrder() {
        Reconciliation result = Reconciliation.compare(
                ChangeSource.BOOKING,
                DAY,
                List.of(total("CONFIRMED", "TRY", 2, "600.00"), total("EXPIRED", "EUR", 1, "40")),
                List.of(total("EXPIRED", "EUR", 1, "40.00"), total("CONFIRMED", "TRY", 2, "600.0")));

        assertThat(result.matches()).isTrue();
        assertThat(result.differences()).isEmpty();
        assertThat(result.source()).isEqualTo(ChangeSource.BOOKING);
        assertThat(result.day()).isEqualTo(DAY);
    }

    /** Bilerek kaybedilmiş olay: sahipte üç, okuma modelinde iki onaylı rezervasyon. */
    @Test
    void aLostEventIsADifferenceInCountAndAmount() {
        Reconciliation result = Reconciliation.compare(
                ChangeSource.BOOKING,
                DAY,
                List.of(total("CONFIRMED", "TRY", 3, "900.00")),
                List.of(total("CONFIRMED", "TRY", 2, "600.00")));

        assertThat(result.matches()).isFalse();
        assertThat(result.differences())
                .containsExactly(
                        new Difference("CONFIRMED", "TRY", 3, 2, new BigDecimal("900.00"), new BigDecimal("600.00")));
    }

    @Test
    void anAmountAloneIsADifference() {
        Reconciliation result = Reconciliation.compare(
                ChangeSource.PAYMENT,
                DAY,
                List.of(total("CAPTURED", "TRY", 1, "300.00")),
                List.of(total("CAPTURED", "TRY", 1, "250.00")));

        assertThat(result.differences()).singleElement().satisfies(difference -> {
            assertThat(difference.ownerCount()).isEqualTo(difference.readModelCount());
            assertThat(difference.ownerAmount()).isEqualByComparingTo("300.00");
        });
    }

    /** Bir tarafın hiç görmediği grup: öbür tarafın sayısı ve tutarı sıfır; gruplar durum, sonra para birimi sırasıyla. */
    @Test
    void aGroupSeenByOneSideOnlyIsADifferenceAgainstZero() {
        Reconciliation result = Reconciliation.compare(
                ChangeSource.PAYMENT,
                DAY,
                List.of(total("REFUNDED", "TRY", 1, "120.00"), total("CAPTURED", "USD", 1, "10.00")),
                List.of(total("DECLINED", "TRY", 1, "90.00"), total("CAPTURED", "EUR", 2, "20.00")));

        assertThat(result.differences())
                .extracting(
                        Difference::status, Difference::currency, Difference::ownerCount, Difference::readModelCount)
                .containsExactly(
                        tuple("CAPTURED", "EUR", 0L, 2L),
                        tuple("CAPTURED", "USD", 1L, 0L),
                        tuple("DECLINED", "TRY", 0L, 1L),
                        tuple("REFUNDED", "TRY", 1L, 0L));
        assertThat(result.differences().getFirst().ownerAmount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    /** Aynı grup iki satırda gelirse toplanır. */
    @Test
    void repeatedGroupsAreSummed() {
        Reconciliation result = Reconciliation.compare(
                ChangeSource.BOOKING,
                DAY,
                List.of(total("CONFIRMED", "TRY", 1, "100.00"), total("CONFIRMED", "TRY", 2, "200.00")),
                List.of(total("CONFIRMED", "TRY", 3, "300.00")));

        assertThat(result.matches()).isTrue();
    }

    private static DailyTotal total(String status, String currency, long count, String amount) {
        return new DailyTotal(status, currency, count, new BigDecimal(amount));
    }
}
