package com.reservation.membership.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlanTermsTest {

    static final Money PRICE = Money.of(new BigDecimal("149.90"), "TRY");

    @Test
    void theLimitsThemselvesAreAllowed() {
        assertThatCode(() -> new PlanTerms(PRICE, 1, 0, 0, 1)).doesNotThrowAnyException();
        assertThatCode(() -> new PlanTerms(PRICE, 12, 99, 720, 100)).doesNotThrowAnyException();
        assertThatCode(() -> new PlanTerms(PRICE, 1, 0, 0, null)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({
        "0,0,0,,MBR-VAL-0003",
        "13,0,0,,MBR-VAL-0003",
        "1,-1,0,,MBR-VAL-0004",
        "1,100,0,,MBR-VAL-0004",
        "1,0,-1,,MBR-VAL-0005",
        "1,0,721,,MBR-VAL-0005",
        "1,0,0,0,MBR-VAL-0006",
        "1,0,0,101,MBR-VAL-0006"
    })
    void aValueOutsideItsLimitsIsRejected(
            int months, int discount, int earlyAccess, @Nullable Integer holds, String code) {
        assertThatThrownBy(() -> new PlanTerms(PRICE, months, discount, earlyAccess, holds))
                .isInstanceOfSatisfying(
                        ValidationException.class, e -> assertThat(e.code()).isEqualTo(code));
    }
}
