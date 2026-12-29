package com.reservation.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Üyeliğin avantajları (ADR-0105): süre, indirimin yuvarlanması, en uzak tarih, kota sınırı. */
class MembershipTest {

    static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    static final MemberBenefits GOLD = new MemberBenefits(10, Duration.ofDays(2), 30);

    @Test
    void benefitsEndExactlyAtValidUntil() {
        var membership =
                new Membership(UUID.randomUUID(), UUID.randomUUID(), new ProviderId(UUID.randomUUID()), 1, GOLD, END);

        assertThat(membership.benefitsAt(END.minusMillis(1))).isEqualTo(GOLD);
        assertThat(membership.benefitsAt(END)).isEqualTo(MemberBenefits.NONE);
    }

    @ParameterizedTest
    @CsvSource({
        "750, TRY, 0, 750.00",
        "750, TRY, 10, 675.00",
        "0.05, TRY, 10, 0.05",
        "0.05, TRY, 11, 0.04",
        "105, JPY, 10, 95",
        "100, TRY, 99, 1.00"
    })
    void discountsRoundHalfUpToTheCurrency(String amount, String currency, int percent, String expected) {
        assertThat(Money.of(new BigDecimal(amount), currency).discountedBy(percent))
                .isEqualTo(Money.of(new BigDecimal(expected), currency));
    }

    @Test
    void aPlanOnlyRaisesTheBaseLimit() {
        assertThat(GOLD.openHoldLimit(20)).isEqualTo(30);
        assertThat(GOLD.openHoldLimit(40)).isEqualTo(40);
        assertThat(MemberBenefits.NONE.openHoldLimit(20)).isEqualTo(20);
    }

    @Test
    void benefitsOutOfRangeAreRejected() {
        for (Runnable invalid : new Runnable[] {
            () -> new MemberBenefits(-1, Duration.ZERO, null),
            () -> new MemberBenefits(100, Duration.ZERO, null),
            () -> new MemberBenefits(0, Duration.ofHours(-1), null),
            () -> new MemberBenefits(0, Duration.ZERO, 0)
        }) {
            assertThatThrownBy(invalid::run)
                    .isInstanceOfSatisfying(
                            ValidationException.class, e -> assertThat(e.code()).isEqualTo("INV-VAL-0034"));
        }
        assertThat(new MemberBenefits(99, Duration.ZERO, 1).maxOpenHolds()).isOne();
    }

    @Test
    void theHorizonLimitsTheEndAndEarlyAccessExtendsIt() {
        Instant now = Instant.parse("2027-01-01T10:00:00Z");
        var terms = new RentalTerms(
                Money.of(BigDecimal.TEN, "TRY"),
                Duration.ofHours(1),
                Duration.ofHours(1),
                Duration.ofHours(8),
                Duration.ofDays(30));
        Instant limit = now.plus(Duration.ofDays(30));
        var last = new TimeRange(limit.minus(Duration.ofHours(1)), limit);
        var beyond = new TimeRange(limit, limit.plus(Duration.ofHours(1)));

        terms.requireWithinHorizon(last, MemberBenefits.NONE, now);
        terms.requireWithinHorizon(beyond, GOLD, now);
        assertThatThrownBy(() -> terms.requireWithinHorizon(beyond, MemberBenefits.NONE, now))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("INV-BUS-0025"));
    }
}
