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

/** Koltuk tutmanın kuralları (ADR-0032). */
class SeatHoldTest {

    static final Event EVENT = EventTest.draft().publish(ORHAN);
    static final HoldId ID = HoldId.newId(NOW.toEpochMilli());

    static List<SeatId> seats(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new SeatId(UUID.randomUUID()))
                .toList();
    }

    static SeatHold place(List<SeatId> seats) {
        return SeatHold.place(ID, EVENT, ZEYNEP, seats, NOW, Duration.ofMinutes(10));
    }

    @Test
    void theRequesterHoldsTheSeatsUntilTheTimeIsUp() {
        List<SeatId> seats = seats(2);

        SeatHold hold = place(seats);

        assertThat(hold.id()).isEqualTo(ID);
        assertThat(hold.eventId()).isEqualTo(EVENT.id());
        assertThat(hold.holderId()).isEqualTo(ZEYNEP.userId());
        assertThat(hold.seats()).containsExactlyElementsOf(seats);
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }

    @Test
    void oneToTenSeatsAreHeldAtOnce() {
        assertThat(place(seats(1)).seats()).hasSize(1);
        assertThat(place(seats(SeatHold.MAX_SEATS)).seats()).hasSize(10);
        assertInvalid(() -> place(List.of()), "INV-VAL-0021");
        assertInvalid(() -> place(seats(SeatHold.MAX_SEATS + 1)), "INV-VAL-0021");
    }

    @Test
    void aSeatIsGivenOnce() {
        SeatId seat = new SeatId(UUID.randomUUID());

        assertInvalid(() -> place(List.of(seat, new SeatId(UUID.randomUUID()), seat)), "INV-VAL-0022");
    }

    /** Redis'e ve yanıta yazılan biçim: yalın UUID. */
    @Test
    void aHoldIdIsWrittenAsItsUuid() {
        assertThat(ID).hasToString(ID.value().toString());
    }

    /** Redis milisaniye saklar; bitiş baştan milisaniyeye kesilir, Redis'ten okunan tutma yazılanla aynı olur. */
    @Test
    void theEndIsInMilliseconds() {
        SeatHold hold = SeatHold.place(ID, EVENT, ZEYNEP, seats(1), NOW.plusNanos(1_234_567), Duration.ofMinutes(10));

        assertThat(hold.expiresAt()).isEqualTo(NOW.plusMillis(1).plus(Duration.ofMinutes(10)));
    }

    @Test
    void theHolderAndAnAdministratorRelease() {
        SeatHold hold = place(seats(1));

        assertThat(hold.isReleasableBy(ZEYNEP)).isTrue();
        assertThat(hold.isReleasableBy(ADA)).isTrue();
        assertThat(hold.isReleasableBy(ORHAN)).isFalse();
    }
}
