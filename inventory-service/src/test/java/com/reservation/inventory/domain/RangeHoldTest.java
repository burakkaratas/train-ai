package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.ADA;
import static com.reservation.inventory.domain.EventTest.ARENA;
import static com.reservation.inventory.domain.EventTest.NOW;
import static com.reservation.inventory.domain.EventTest.ORHAN;
import static com.reservation.inventory.domain.EventTest.ZEYNEP;
import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static com.reservation.inventory.domain.EventTest.assertRejected;
import static com.reservation.inventory.domain.RentalTermsTest.MEETING_ROOM;
import static com.reservation.inventory.domain.RentalTermsTest.range;
import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.BusinessException.Reason;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Doğrudan aralık tutması (ADR-0037): kaynak kiralanmalı, aralık gelecekte ve koşullara uygun. */
class RangeHoldTest {

    static final Duration TTL = Duration.ofMinutes(10);

    /** Slotsuz, 15 dakika hazırlık süreli toplantı odası. */
    static final Resource ROOM = Resource.define(
            ResourceId.newId(0), ORHAN, "Toplantı odası", List.of(), Duration.ofMinutes(15), MEETING_ROOM);

    static final TimeRange AFTERNOON = range("2027-01-15T14:00:00Z", "2027-01-15T16:00:00Z");

    static RangeHold place(Resource resource, TimeRange range, Instant now) {
        return RangeHold.place(HoldId.newId(0), resource, ZEYNEP, range, MemberBenefits.NONE, now, TTL);
    }

    @Test
    void aHoldIsPricedAndExpires() {
        Instant now = NOW.plusNanos(1_234_567);
        RangeHold hold = place(ROOM, AFTERNOON, now);

        assertThat(hold.resourceId()).isEqualTo(ROOM.id());
        assertThat(hold.holderId()).isEqualTo(ZEYNEP.userId());
        assertThat(hold.range()).isEqualTo(AFTERNOON);
        assertThat(hold.price()).isEqualTo(Money.of(new BigDecimal("800"), "TRY"));
        // Milisaniyeye kesilir: tablo mikro saniye tutar, geri okunan aynı olsun.
        assertThat(hold.expiresAt()).isEqualTo(Instant.parse("2026-12-14T10:10:00.001Z"));
    }

    /** Kaplanan aralık: kiralama ve ardından hazırlık süresi. */
    @Test
    void theHoldOccupiesTheRangeAndTheTurnover() {
        assertThat(place(ROOM, AFTERNOON, NOW).occupancyOn(ROOM))
                .isEqualTo(range("2027-01-15T14:00:00Z", "2027-01-15T16:15:00Z"));
    }

    /** Sıra: önce kaynak kiralanıyor mu (409), sonra aralık gelecekte mi, sonra koşullar (400). */
    @Test
    void aHoldNeedsARentableResourceAFutureStartAndTheTerms() {
        assertRejected(
                () -> place(ARENA, range("2020-01-01T00:00:00Z", "2020-01-01T00:01:00Z"), NOW),
                Reason.CONFLICT,
                "INV-BUS-0014");
        assertInvalid(() -> place(ROOM, range("2026-12-14T10:00:00Z", "2026-12-14T11:00:00Z"), NOW), "INV-VAL-0004");
        assertInvalid(() -> place(ROOM, range("2020-01-01T00:00:00Z", "2020-01-01T00:01:00Z"), NOW), "INV-VAL-0004");
        assertInvalid(() -> place(ROOM, range("2027-01-15T14:10:00Z", "2027-01-15T15:10:00Z"), NOW), "INV-VAL-0029");
        assertInvalid(() -> place(ROOM, range("2027-01-15T14:00:00Z", "2027-01-15T14:30:00Z"), NOW), "INV-VAL-0030");
    }

    @Test
    void theHolderOrAnAdministratorReleases() {
        RangeHold hold = place(ROOM, AFTERNOON, NOW);

        assertThat(hold.isReleasableBy(ZEYNEP)).isTrue();
        assertThat(hold.isReleasableBy(ADA)).isTrue();
        assertThat(hold.isReleasableBy(ORHAN)).isFalse();
    }
}
