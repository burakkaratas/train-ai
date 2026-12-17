package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.ADA;
import static com.reservation.inventory.domain.EventTest.NOW;
import static com.reservation.inventory.domain.EventTest.ORHAN;
import static com.reservation.inventory.domain.EventTest.ZEYNEP;
import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Adet tutmanın ve havuzun kuralları (ADR-0040). */
class QuantityHoldTest {

    static final Event EVENT = EventTest.draft().publish(ORHAN);
    static final HoldId ID = HoldId.newId(NOW.toEpochMilli());
    static final SectionCode SAHA = new SectionCode("SAHA");

    static QuantityHold place(int quantity) {
        return QuantityHold.place(ID, EVENT, SAHA, ZEYNEP, quantity, NOW, Duration.ofMinutes(10));
    }

    @Test
    void theRequesterHoldsThePlacesUntilTheTimeIsUp() {
        QuantityHold hold = place(4);

        assertThat(hold.id()).isEqualTo(ID);
        assertThat(hold.eventId()).isEqualTo(EVENT.id());
        assertThat(hold.section()).isEqualTo(SAHA);
        assertThat(hold.holderId()).isEqualTo(ZEYNEP.userId());
        assertThat(hold.quantity()).isEqualTo(4);
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }

    @Test
    void oneToTenPlacesAreHeldAtOnce() {
        assertThat(place(1).quantity()).isOne();
        assertThat(place(QuantityHold.MAX_QUANTITY).quantity()).isEqualTo(10);
        assertInvalid(() -> place(0), "INV-VAL-0032");
        assertInvalid(() -> place(QuantityHold.MAX_QUANTITY + 1), "INV-VAL-0032");
    }

    @Test
    void theEndIsInMilliseconds() {
        QuantityHold hold =
                QuantityHold.place(ID, EVENT, SAHA, ZEYNEP, 1, NOW.plusNanos(1_234_567), Duration.ofMinutes(10));

        assertThat(hold.expiresAt()).isEqualTo(NOW.plusMillis(1).plus(Duration.ofMinutes(10)));
    }

    @Test
    void theHolderAndAnAdministratorRelease() {
        QuantityHold hold = place(1);

        assertThat(hold.isReleasableBy(ZEYNEP)).isTrue();
        assertThat(hold.isReleasableBy(ADA)).isTrue();
        assertThat(hold.isReleasableBy(ORHAN)).isFalse();
    }

    /** Redis'in sınırı: kapasite − satılan − tablodaki tutmalar; eksiye düşmez. */
    @Test
    void thePoolLeavesTheRestToRedis() {
        assertThat(new Pool(SAHA, 20, 5, 3).availableOutsideRedis()).isEqualTo(12);
        assertThat(new Pool(SAHA, 20, 15, 5).availableOutsideRedis()).isZero();
        assertThat(new Pool(SAHA, 20, 18, 5).availableOutsideRedis()).isZero();
    }
}
