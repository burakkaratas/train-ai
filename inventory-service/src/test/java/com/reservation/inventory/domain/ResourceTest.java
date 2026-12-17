package com.reservation.inventory.domain;

import static com.reservation.inventory.domain.EventTest.ADA;
import static com.reservation.inventory.domain.EventTest.ARENA;
import static com.reservation.inventory.domain.EventTest.ORHAN;
import static com.reservation.inventory.domain.EventTest.ZEYNEP;
import static com.reservation.inventory.domain.EventTest.assertInvalid;
import static com.reservation.inventory.domain.EventTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

import com.reservation.platform.error.BusinessException.Reason;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Kaynağın kuralları (ADR-0031): düzen, sınırlar, sahiplik. */
class ResourceTest {

    private static Section section(String code, SeatRow... rows) {
        return new Section(new SectionCode(code), List.of(rows));
    }

    private static Resource resource(Section... sections) {
        return Resource.define(ResourceId.newId(0), ORHAN, "Kaynak", List.of(sections), Duration.ZERO, null);
    }

    @Test
    void theCapacityIsTheSeatCount() {
        assertThat(ARENA.seatCount()).isEqualTo(25);
        assertThat(ARENA.sections().getFirst().seatCount()).isEqualTo(20);
        assertThat(ARENA.sectionCodes()).containsExactly(new SectionCode("A"), new SectionCode("B"));
        assertThat(ARENA.ownerId()).isEqualTo(ORHAN.asProvider());
    }

    @Test
    void theLayoutIsValidated() {
        assertInvalid(
                () -> Resource.define(ResourceId.newId(0), ORHAN, " ", ARENA.sections(), Duration.ZERO, null),
                "INV-VAL-0006");
        assertInvalid(() -> resource(), "INV-VAL-0007");
        assertInvalid(
                () -> resource(section("A", new SeatRow("1", 1)), section("A", new SeatRow("1", 1))), "INV-VAL-0008");
        assertInvalid(() -> section("A", new SeatRow("1", 1), new SeatRow("1", 2)), "INV-VAL-0009");
        assertInvalid(() -> new Section(new SectionCode("A"), List.of()), "INV-VAL-0017");
    }

    /** ADR-0036: hazırlık süresi 0 ile 24 saat arası; sınırlar dahil. */
    @Test
    void theTurnoverIsBetweenZeroAndADay() {
        List<Section> layout = ARENA.sections();
        assertThat(Resource.define(ResourceId.newId(0), ORHAN, "Oda", layout, Duration.ofHours(24), null)
                        .turnover())
                .isEqualTo(Duration.ofHours(24));
        assertInvalid(
                () -> Resource.define(ResourceId.newId(0), ORHAN, "Oda", layout, Duration.ofMinutes(-1), null),
                "INV-VAL-0025");
        assertInvalid(
                () -> Resource.define(ResourceId.newId(0), ORHAN, "Oda", layout, Duration.ofMinutes(24 * 60 + 1), null),
                "INV-VAL-0025");
    }

    /** Sınırlar tam değerde: 1 ve 200 koltuklu sıra geçerli, 0 ve 201 değil. */
    @Test
    void aRowHasBetweenOneAndTwoHundredSeats() {
        assertThat(new SeatRow("1", 1).seats()).isEqualTo(1);
        assertThat(new SeatRow("1", SeatRow.MAX_SEATS).seats()).isEqualTo(200);
        assertInvalid(() -> new SeatRow("1", 0), "INV-VAL-0010");
        assertInvalid(() -> new SeatRow("1", SeatRow.MAX_SEATS + 1), "INV-VAL-0010");
    }

    /** 100 sıra x 200 koltuk = 20.000 geçerli; bir koltuk daha fazlası değil. */
    @Test
    void aResourceHasAtMostTwentyThousandSeats() {
        List<SeatRow> rows = new ArrayList<>();
        for (int row = 1; row <= 100; row++) {
            rows.add(new SeatRow(String.valueOf(row), SeatRow.MAX_SEATS));
        }
        Section full = new Section(new SectionCode("A"), rows);

        assertThat(resource(full).seatCount()).isEqualTo(Resource.MAX_SEATS);
        assertInvalid(() -> resource(full, section("B", new SeatRow("1", 1))), "INV-VAL-0011");
    }

    @Test
    void codesAndLabelsHaveAFormat() {
        assertThat(new SectionCode("VIP-1")).hasToString("VIP-1");
        assertInvalid(() -> new SectionCode("a"), "INV-VAL-0019");
        assertInvalid(() -> new SectionCode("A:B"), "INV-VAL-0019");
        assertInvalid(() -> new SectionCode("-A"), "INV-VAL-0019");
        assertInvalid(() -> new SectionCode(String.join("", Collections.nCopies(17, "A"))), "INV-VAL-0019");
        assertInvalid(() -> new SeatRow("1 A", 1), "INV-VAL-0020");
        assertInvalid(() -> new SeatRow("123456789", 1), "INV-VAL-0020");
    }

    /** Yanıttaki fiyatlar bölüm koduna göre sıralı (EventResponse). */
    @Test
    void sectionCodesSortByTheirText() {
        assertThat(Stream.of("B", "VIP", "A", "10").map(SectionCode::new).sorted())
                .extracting(SectionCode::value)
                .containsExactly("10", "A", "B", "VIP");
    }

    @Test
    void onlyTheOwnerAndAdminsUseTheResource() {
        assertThatNoException().isThrownBy(() -> ARENA.requireUsableBy(ORHAN));
        assertThatNoException().isThrownBy(() -> ARENA.requireUsableBy(ADA));
        assertRejected(() -> ARENA.requireUsableBy(ZEYNEP), Reason.ACCESS_DENIED, "INV-BUS-0007");
    }

    @Test
    void idsAreWrittenAsTheBareUuid() {
        UUID value = UUID.fromString("0193f000-0000-7000-8000-000000000001");

        assertThat(new ResourceId(value)).hasToString(value.toString());
        assertThat(new SeatId(value)).hasToString(value.toString());
    }
    /** ADR-0037: koltuksuz kaynak kiralama koşuluyla olur; ikisi de yoksa 400. */
    @Test
    void aSeatlessResourceNeedsRentalTerms() {
        Resource room = Resource.define(
                ResourceId.newId(0), ORHAN, "Oda", List.of(), Duration.ZERO, RentalTermsTest.MEETING_ROOM);

        assertThat(room.seatCount()).isZero();
        assertThat(room.rental()).isEqualTo(RentalTermsTest.MEETING_ROOM);
        assertThat(room.requireRentable()).isEqualTo(RentalTermsTest.MEETING_ROOM);
        assertInvalid(
                () -> Resource.define(ResourceId.newId(0), ORHAN, "Oda", List.of(), Duration.ZERO, null),
                "INV-VAL-0007");
    }

    /** ADR-0037: koltuklu etkinlik koltuksuz kaynakta açılmaz; kiralama koşulu olmayan kaynak doğrudan kiralanmaz. */
    @Test
    void seatsAndRentalAreRequiredWhereUsed() {
        Resource room = Resource.define(
                ResourceId.newId(0), ORHAN, "Oda", List.of(), Duration.ZERO, RentalTermsTest.MEETING_ROOM);

        assertRejected(room::requireSeats, Reason.CONFLICT, "INV-BUS-0015");
        assertRejected(ARENA::requireRentable, Reason.CONFLICT, "INV-BUS-0014");
        assertThatNoException().isThrownBy(ARENA::requireSeats);
    }
}
