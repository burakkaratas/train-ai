package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Kiralama koşulları (ADR-0037): adım, en kısa ve en uzun süre, hizalama, fiyat. Sınırlar tam değerde. */
class RentalTermsTest {

    static final Money HOURLY = Money.of(new BigDecimal("400"), "TRY");
    static final Instant MIDNIGHT = Instant.parse("2027-01-15T00:00:00Z");

    /** 30 dakikalık adım, en kısa 1 saat, en uzun 8 saat, saati 400 TRY. */
    static final RentalTerms MEETING_ROOM = terms(30, 60, 480);

    static RentalTerms terms(int increment, int minimum, int maximum) {
        return new RentalTerms(
                HOURLY, Duration.ofMinutes(increment), Duration.ofMinutes(minimum), Duration.ofMinutes(maximum));
    }

    static TimeRange range(String start, String end) {
        return new TimeRange(Instant.parse(start), Instant.parse(end));
    }

    @Test
    void theIncrementIsAtLeastFiveWholeMinutesAndDividesADay() {
        assertThatNoException().isThrownBy(() -> terms(5, 5, 5));
        assertThatNoException().isThrownBy(() -> terms(1440, 1440, 1440));
        assertInvalid(() -> terms(4, 4, 4), "INV-VAL-0027");
        assertInvalid(() -> terms(7, 7, 7), "INV-VAL-0027");
        assertInvalid(() -> terms(2880, 2880, 2880), "INV-VAL-0027");
        assertInvalid(
                () -> new RentalTerms(
                        HOURLY, Duration.ofMinutes(15).plusSeconds(1), Duration.ofHours(1), Duration.ofHours(1)),
                "INV-VAL-0027");
    }

    @Test
    void theDurationsAreMultiplesOfTheIncrementAndOrdered() {
        assertThatNoException().isThrownBy(() -> terms(30, 30, 31 * 1440));
        assertInvalid(() -> terms(30, 45, 480), "INV-VAL-0028");
        assertInvalid(() -> terms(30, 60, 470), "INV-VAL-0028");
        assertInvalid(() -> terms(30, 0, 480), "INV-VAL-0028");
        assertInvalid(() -> terms(30, 480, 60), "INV-VAL-0028");
        assertInvalid(() -> terms(30, 60, 31 * 1440 + 30), "INV-VAL-0028");
        assertInvalid(
                () -> new RentalTerms(
                        HOURLY, Duration.ofMinutes(30), Duration.ofHours(1).plusSeconds(1), Duration.ofHours(2)),
                "INV-VAL-0028");
    }

    /** Hizalama UTC'de, gece yarısından: 30 dakikalık adımda :00 ve :30. Saniyenin altı da sıfır olmalı. */
    @Test
    void aRangeIsAlignedToTheIncrement() {
        assertThatNoException()
                .isThrownBy(() -> MEETING_ROOM.requireFits(range("2027-01-15T14:30:00Z", "2027-01-15T16:00:00Z")));
        assertInvalid(
                () -> MEETING_ROOM.requireFits(range("2027-01-15T14:15:00Z", "2027-01-15T16:15:00Z")), "INV-VAL-0029");
        assertInvalid(
                () -> MEETING_ROOM.requireFits(range("2027-01-15T14:00:00Z", "2027-01-15T15:45:00Z")), "INV-VAL-0029");
        assertInvalid(
                () -> MEETING_ROOM.requireFits(
                        new TimeRange(MIDNIGHT.plusMillis(1), MIDNIGHT.plus(Duration.ofHours(2)))),
                "INV-VAL-0029");
        assertInvalid(
                () -> MEETING_ROOM.requireFits(new TimeRange(
                        MIDNIGHT, MIDNIGHT.plus(Duration.ofHours(2)).plusNanos(1))),
                "INV-VAL-0029");
    }

    @Test
    void theDurationIsWithinTheBounds() {
        assertThatNoException()
                .isThrownBy(() -> MEETING_ROOM.requireFits(range("2027-01-15T14:00:00Z", "2027-01-15T15:00:00Z")));
        assertThatNoException()
                .isThrownBy(() -> MEETING_ROOM.requireFits(range("2027-01-15T08:00:00Z", "2027-01-15T16:00:00Z")));
        assertInvalid(
                () -> MEETING_ROOM.requireFits(range("2027-01-15T14:00:00Z", "2027-01-15T14:30:00Z")), "INV-VAL-0030");
        assertInvalid(
                () -> MEETING_ROOM.requireFits(range("2027-01-15T08:00:00Z", "2027-01-15T16:30:00Z")), "INV-VAL-0030");
    }

    /** Fiyat süre × saatlik ücret; kuruşa yarım yukarı yuvarlanır, kuruşsuz para biriminde tam sayıya. */
    @Test
    void thePriceIsTheDurationTimesTheHourlyRate() {
        assertThat(MEETING_ROOM.priceOf(range("2027-01-15T14:00:00Z", "2027-01-15T15:30:00Z")))
                .isEqualTo(Money.of(new BigDecimal("600.00"), "TRY"));

        RentalTerms odd = new RentalTerms(
                Money.of(new BigDecimal("0.07"), "TRY"),
                Duration.ofMinutes(5),
                Duration.ofMinutes(5),
                Duration.ofHours(1));
        // 0,07 × 5 / 60 = 0,005833 → 0,01
        assertThat(odd.priceOf(range("2027-01-15T14:00:00Z", "2027-01-15T14:05:00Z")))
                .isEqualTo(Money.of(new BigDecimal("0.01"), "TRY"));

        RentalTerms yen = new RentalTerms(
                Money.of(new BigDecimal("1000"), "JPY"),
                Duration.ofMinutes(5),
                Duration.ofMinutes(5),
                Duration.ofHours(1));
        // 1000 × 5 / 60 = 83,33 → 83
        assertThat(yen.priceOf(range("2027-01-15T14:00:00Z", "2027-01-15T14:05:00Z")))
                .isEqualTo(Money.of(new BigDecimal("83"), "JPY"));
    }

    /** Mesajdaki süreler dakika (ISO-8601 süresi değil). */
    @Test
    void theMessageArgumentsAreMinutes() {
        assertThatThrownBy(() -> terms(30, 45, 480))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        invalid -> assertThat(invalid.args()).containsExactly(45L, 480L, 30L, RentalTerms.MAX_DAYS));
    }
}
