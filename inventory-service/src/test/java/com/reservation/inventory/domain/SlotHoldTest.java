package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.ADA;
import static com.reservation.inventory.domain.EventTest.NOW;
import static com.reservation.inventory.domain.EventTest.ORHAN;
import static com.reservation.inventory.domain.EventTest.ZEYNEP;
import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Slot tutmanın kuralları (ADR-0032). */
class SlotHoldTest {

    static final Event EVENT = EventTest.draft().publish(ORHAN);
    static final HoldId ID = HoldId.newId(NOW.toEpochMilli());

    static List<SlotId> slots(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new SlotId(UUID.randomUUID()))
                .toList();
    }

    static SlotHold place(List<SlotId> slots) {
        return SlotHold.place(ID, EVENT, ZEYNEP, slots, NOW, Duration.ofMinutes(10));
    }

    @Test
    void theRequesterHoldsTheSlotsUntilTheTimeIsUp() {
        List<SlotId> slots = slots(2);

        SlotHold hold = place(slots);

        assertThat(hold.id()).isEqualTo(ID);
        assertThat(hold.eventId()).isEqualTo(EVENT.id());
        assertThat(hold.holderId()).isEqualTo(ZEYNEP.userId());
        assertThat(hold.slots()).containsExactlyElementsOf(slots);
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }

    @Test
    void oneToTenSlotsAreHeldAtOnce() {
        assertThat(place(slots(1)).slots()).hasSize(1);
        assertThat(place(slots(SlotHold.MAX_SLOTS)).slots()).hasSize(10);
        assertInvalid(() -> place(List.of()), "INV-VAL-0021");
        assertInvalid(() -> place(slots(SlotHold.MAX_SLOTS + 1)), "INV-VAL-0021");
    }

    @Test
    void aSlotIsGivenOnce() {
        SlotId slot = new SlotId(UUID.randomUUID());

        assertInvalid(() -> place(List.of(slot, new SlotId(UUID.randomUUID()), slot)), "INV-VAL-0022");
    }

    /** Redis'e ve yanıta yazılan biçim: yalın UUID. */
    @Test
    void aHoldIdIsWrittenAsItsUuid() {
        assertThat(ID).hasToString(ID.value().toString());
    }

    /** Redis milisaniye saklar; bitiş baştan milisaniyeye kesilir, Redis'ten okunan tutma yazılanla aynı olur. */
    @Test
    void theEndIsInMilliseconds() {
        SlotHold hold = SlotHold.place(ID, EVENT, ZEYNEP, slots(1), NOW.plusNanos(1_234_567), Duration.ofMinutes(10));

        assertThat(hold.expiresAt()).isEqualTo(NOW.plusMillis(1).plus(Duration.ofMinutes(10)));
    }

    @Test
    void theHolderAndAnAdministratorRelease() {
        SlotHold hold = place(slots(1));

        assertThat(hold.isReleasableBy(ZEYNEP)).isTrue();
        assertThat(hold.isReleasableBy(ADA)).isTrue();
        assertThat(hold.isReleasableBy(ORHAN)).isFalse();
    }
}
