package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Para (ADR-0031): tutar BigDecimal, kuruş hanesi para biriminin hanesi kadar. */
class MoneyTest {

    @Test
    void theAmountIsKeptWithTheCurrencysDigits() {
        assertThat(Money.of(new BigDecimal("10.5"), "TRY").amount())
                .isEqualByComparingTo("10.50")
                .hasToString("10.50");
        assertThat(Money.of(new BigDecimal("1000"), "JPY").amount()).hasToString("1000");
        assertThat(Money.of(BigDecimal.ZERO, "TRY").amount()).hasToString("0.00");
        assertThat(Money.of(new BigDecimal("10.50"), "TRY")).isEqualTo(Money.of(new BigDecimal("10.5"), "TRY"));
    }

    @Test
    void invalidAmountsAreRejected() {
        assertInvalid(() -> Money.of(new BigDecimal("10.001"), "TRY"), "INV-VAL-0014");
        assertInvalid(() -> Money.of(new BigDecimal("10.5"), "JPY"), "INV-VAL-0014");
        assertInvalid(() -> Money.of(new BigDecimal("-0.01"), "TRY"), "INV-VAL-0014");
        assertInvalid(() -> Money.of(new BigDecimal("10000000000"), "TRY"), "INV-VAL-0014");
        assertThat(Money.of(new BigDecimal("9999999999.99"), "TRY").amount()).hasToString("9999999999.99");
    }

    @Test
    void unknownCurrenciesAreRejected() {
        assertInvalid(() -> Money.of(BigDecimal.ONE, "XYZ"), "INV-VAL-0016");
        assertInvalid(() -> Money.of(BigDecimal.ONE, "try"), "INV-VAL-0016");
    }
}
