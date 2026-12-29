package com.reservation.membership.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyTest {

    @Test
    void theAmountIsKeptWithTheCurrencysMinorUnits() {
        assertThat(Money.of(new BigDecimal("10.5"), "TRY").amount()).isEqualTo(new BigDecimal("10.50"));
        assertThat(Money.of(new BigDecimal("10.00"), "JPY").amount()).isEqualTo(new BigDecimal("10"));
        assertThat(Money.of(new BigDecimal("0.01"), "TRY").amount()).isEqualTo(new BigDecimal("0.01"));
        assertThat(Money.of(new BigDecimal("9999999999.99"), "TRY").amount())
                .isEqualTo(new BigDecimal("9999999999.99"));
    }

    /** Aynı ücret farklı yazılsa da eşit: "koşullar aynı" kuralı buna dayanır. */
    @Test
    void theSamePriceIsEqualHoweverItIsWritten() {
        assertThat(Money.of(new BigDecimal("10.5"), "TRY")).isEqualTo(Money.of(new BigDecimal("10.500"), "TRY"));
    }

    /** KWD'nin üç hanesi var ama sütun iki hane saklar: sessizce yuvarlanmaz, reddedilir. */
    @ParameterizedTest
    @CsvSource({"0,TRY", "-1,TRY", "10.001,TRY", "10.5,JPY", "10000000000,TRY", "1.001,KWD"})
    void anInvalidAmountIsRejected(BigDecimal amount, String currency) {
        assertThatThrownBy(() -> Money.of(amount, currency))
                .isInstanceOfSatisfying(
                        ValidationException.class, e -> assertThat(e.code()).isEqualTo("MBR-VAL-0001"));
    }

    @Test
    void anUnknownCurrencyIsRejected() {
        assertThatThrownBy(() -> Money.of(BigDecimal.TEN, "ZZZ"))
                .isInstanceOfSatisfying(
                        ValidationException.class, e -> assertThat(e.code()).isEqualTo("MBR-VAL-0002"));
    }
}
