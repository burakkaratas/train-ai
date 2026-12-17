package com.ticketing.event.domain;

import static com.ticketing.event.domain.EventTest.ADA;
import static com.ticketing.event.domain.EventTest.ARENA;
import static com.ticketing.event.domain.EventTest.ORHAN;
import static com.ticketing.event.domain.EventTest.ZEYNEP;
import static com.ticketing.event.domain.EventTest.assertInvalid;
import static com.ticketing.event.domain.EventTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

import com.ticketing.platform.error.BusinessException.Reason;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Salonun kuralları (ADR-0031): düzen, sınırlar, sahiplik. */
class VenueTest {

    private static Section section(String code, SeatRow... rows) {
        return new Section(new SectionCode(code), List.of(rows));
    }

    private static Venue venue(Section... sections) {
        return Venue.define(VenueId.newId(0), ORHAN, "Salon", List.of(sections));
    }

    @Test
    void theCapacityIsTheSeatCount() {
        assertThat(ARENA.seatCount()).isEqualTo(25);
        assertThat(ARENA.sections().getFirst().seatCount()).isEqualTo(20);
        assertThat(ARENA.sectionCodes()).containsExactly(new SectionCode("A"), new SectionCode("B"));
        assertThat(ARENA.ownerId()).isEqualTo(ORHAN.asOrganizer());
    }

    @Test
    void theLayoutIsValidated() {
        assertInvalid(() -> Venue.define(VenueId.newId(0), ORHAN, " ", ARENA.sections()), "EVT-VAL-0006");
        assertInvalid(() -> venue(), "EVT-VAL-0007");
        assertInvalid(
                () -> venue(section("A", new SeatRow("1", 1)), section("A", new SeatRow("1", 1))), "EVT-VAL-0008");
        assertInvalid(() -> section("A", new SeatRow("1", 1), new SeatRow("1", 2)), "EVT-VAL-0009");
        assertInvalid(() -> new Section(new SectionCode("A"), List.of()), "EVT-VAL-0017");
    }

    /** Sınırlar tam değerde: 1 ve 200 koltuklu sıra geçerli, 0 ve 201 değil. */
    @Test
    void aRowHasBetweenOneAndTwoHundredSeats() {
        assertThat(new SeatRow("1", 1).seats()).isEqualTo(1);
        assertThat(new SeatRow("1", SeatRow.MAX_SEATS).seats()).isEqualTo(200);
        assertInvalid(() -> new SeatRow("1", 0), "EVT-VAL-0010");
        assertInvalid(() -> new SeatRow("1", SeatRow.MAX_SEATS + 1), "EVT-VAL-0010");
    }

    /** 100 sıra x 200 koltuk = 20.000 geçerli; bir koltuk daha fazlası değil. */
    @Test
    void aVenueHasAtMostTwentyThousandSeats() {
        List<SeatRow> rows = new ArrayList<>();
        for (int row = 1; row <= 100; row++) {
            rows.add(new SeatRow(String.valueOf(row), SeatRow.MAX_SEATS));
        }
        Section full = new Section(new SectionCode("A"), rows);

        assertThat(venue(full).seatCount()).isEqualTo(Venue.MAX_SEATS);
        assertInvalid(() -> venue(full, section("B", new SeatRow("1", 1))), "EVT-VAL-0011");
    }

    @Test
    void codesAndLabelsHaveAFormat() {
        assertThat(new SectionCode("VIP-1")).hasToString("VIP-1");
        assertInvalid(() -> new SectionCode("a"), "EVT-VAL-0019");
        assertInvalid(() -> new SectionCode("A:B"), "EVT-VAL-0019");
        assertInvalid(() -> new SectionCode("-A"), "EVT-VAL-0019");
        assertInvalid(() -> new SectionCode(String.join("", Collections.nCopies(17, "A"))), "EVT-VAL-0019");
        assertInvalid(() -> new SeatRow("1 A", 1), "EVT-VAL-0020");
        assertInvalid(() -> new SeatRow("123456789", 1), "EVT-VAL-0020");
    }

    /** Yanıttaki fiyatlar bölüm koduna göre sıralı (EventResponse). */
    @Test
    void sectionCodesSortByTheirText() {
        assertThat(Stream.of("B", "VIP", "A", "10").map(SectionCode::new).sorted())
                .extracting(SectionCode::value)
                .containsExactly("10", "A", "B", "VIP");
    }

    @Test
    void onlyTheOwnerAndAdminsUseTheVenue() {
        assertThatNoException().isThrownBy(() -> ARENA.requireUsableBy(ORHAN));
        assertThatNoException().isThrownBy(() -> ARENA.requireUsableBy(ADA));
        assertRejected(() -> ARENA.requireUsableBy(ZEYNEP), Reason.ACCESS_DENIED, "EVT-BUS-0007");
    }

    @Test
    void idsAreWrittenAsTheBareUuid() {
        UUID value = UUID.fromString("0193f000-0000-7000-8000-000000000001");

        assertThat(new VenueId(value)).hasToString(value.toString());
        assertThat(new SeatId(value)).hasToString(value.toString());
    }
}
