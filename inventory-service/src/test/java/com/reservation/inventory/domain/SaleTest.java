package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.NOW;
import static com.reservation.inventory.domain.EventTest.ORHAN;
import static com.reservation.inventory.domain.EventTest.ZEYNEP;
import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static com.reservation.inventory.domain.EventTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.BusinessException.Reason;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Satışın fiyatı ve satılabilirlik (ADR-0042). Bölüm A 750 TRY, B 300 TRY. */
class SaleTest {

    static final Event EVENT = EventTest.draft().publish(ORHAN);
    static final SectionCode A = new SectionCode("A");
    static final SectionCode B = new SectionCode("B");
    static final Instant LATER = NOW.plus(Duration.ofMinutes(3));

    static Money tl(String amount) {
        return Money.of(new BigDecimal(amount), "TRY");
    }

    static EventSlot slot(SectionCode section) {
        return new EventSlot(new SlotId(UUID.randomUUID()), section, "1", 1, SlotStatus.AVAILABLE);
    }

    @Test
    void aSlotSaleCostsTheSumOfItsSlotsSectionPrices() {
        EventSlot inA = slot(A);
        EventSlot inB = slot(B);
        SlotHold hold = SlotHold.place(
                HoldId.newId(NOW.toEpochMilli()),
                EVENT,
                ZEYNEP,
                List.of(inA.id(), inB.id()),
                NOW,
                Duration.ofMinutes(10));

        SlotSale sale = SlotSale.of(hold, EVENT, List.of(inB, inA), "booking-service", LATER);

        assertThat(sale.price()).isEqualTo(tl("1050"));
        assertThat(sale.slots()).containsExactly(inA.id(), inB.id());
        assertThat(sale.holdId()).isEqualTo(hold.id());
        assertThat(sale.holderId()).isEqualTo(ZEYNEP.userId());
        assertThat(sale.soldBy()).isEqualTo("booking-service");
        assertThat(sale.soldAt()).isEqualTo(LATER);
    }

    @Test
    void aSlotThatIsNotInTheEventCannotBePriced() {
        EventSlot inA = slot(A);
        SlotHold hold = SlotHold.place(
                HoldId.newId(NOW.toEpochMilli()),
                EVENT,
                ZEYNEP,
                List.of(inA.id(), new SlotId(UUID.randomUUID())),
                NOW,
                Duration.ofMinutes(10));

        assertInvalid(() -> SlotSale.of(hold, EVENT, List.of(inA), "booking-service", LATER), "INV-VAL-0023");
    }

    @Test
    void aQuantitySaleCostsTheSectionPriceTimesTheQuantity() {
        QuantityHold hold =
                QuantityHold.place(HoldId.newId(NOW.toEpochMilli()), EVENT, B, ZEYNEP, 3, NOW, Duration.ofMinutes(10));

        QuantitySale sale = QuantitySale.of(hold, EVENT, "booking-service", LATER);

        assertThat(sale.price()).isEqualTo(tl("900"));
        assertThat(sale.quantity()).isEqualTo(3);
        assertThat(sale.section()).isEqualTo(B);
    }

    @Test
    void aRangeSaleCostsWhatTheHoldShowed() {
        var range = new TimeRange(
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plus(Duration.ofHours(2)));
        RangeHold hold = new RangeHold(
                HoldId.newId(NOW.toEpochMilli()),
                new ResourceId(UUID.randomUUID()),
                ZEYNEP.userId(),
                range,
                tl("800"),
                NOW.plus(Duration.ofMinutes(10)));

        RangeSale sale = RangeSale.of(hold, "booking-service", LATER);

        assertThat(sale.price()).isEqualTo(tl("800"));
        assertThat(sale.range()).isEqualTo(range);
        assertThat(sale.resourceId()).isEqualTo(hold.resourceId());
    }

    @Test
    void onlyAPublishedEventsHoldIsSellable() {
        EVENT.requireSellable();

        assertRejected(() -> EventTest.draft().requireSellable(), Reason.CONFLICT, "INV-BUS-0019");
        assertRejected(() -> EVENT.cancel(ORHAN).requireSellable(), Reason.CONFLICT, "INV-BUS-0019");
    }

    @Test
    void aSectionWithoutAPriceIsNotInTheEvent() {
        assertThat(EVENT.priceOf(A)).isEqualTo(tl("750"));
        assertInvalid(() -> EVENT.priceOf(new SectionCode("SAHA")), "INV-VAL-0013");
    }

    @Test
    void amountsAddAndMultiplyInOneCurrency() {
        assertThat(tl("750").plus(tl("300.50"))).isEqualTo(tl("1050.50"));
        assertThat(tl("300.50").times(3)).isEqualTo(tl("901.50"));
        assertThat(tl("300").times(0)).isEqualTo(tl("0"));
        assertInvalid(() -> tl("1").plus(Money.of(BigDecimal.ONE, "EUR")), "INV-VAL-0015");
    }
}
