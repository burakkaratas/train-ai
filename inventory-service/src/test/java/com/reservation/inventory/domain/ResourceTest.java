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

    private static Section section(String code, SlotRow... rows) {
        return new Section(new SectionCode(code), List.of(rows));
    }

    private static Resource resource(Section... sections) {
        return Resource.define(ResourceId.newId(0), ORHAN, "Kaynak", List.of(sections), Duration.ZERO, null);
    }

    @Test
    void theCapacityIsTheSlotCount() {
        assertThat(ARENA.slotCount()).isEqualTo(25);
        assertThat(ARENA.sections().getFirst().slotCount()).isEqualTo(20);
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
                () -> resource(section("A", new SlotRow("1", 1)), section("A", new SlotRow("1", 1))), "INV-VAL-0008");
        assertInvalid(() -> section("A", new SlotRow("1", 1), new SlotRow("1", 2)), "INV-VAL-0009");
        assertInvalid(() -> new Section(new SectionCode("A"), List.of()), "INV-VAL-0017");
    }

    /** ADR-0040: ayakta bölümün sırası yok, kapasitesi var; bölüm ikisinden biridir. */
    @Test
    void aStandingSectionHasOnlyACapacity() {
        SectionCode saha = new SectionCode("SAHA");
        Section standing = Section.standing(saha, 500);
        Resource mixed = resource(section("A", new SlotRow("1", 10)), standing);

        assertThat(standing.isStanding()).isTrue();
        assertThat(standing.rows()).isEmpty();
        assertThat(standing.slotCount()).isZero();
        assertThat(standing.capacity()).isEqualTo(500);
        assertThat(section("A", new SlotRow("1", 10)).isStanding()).isFalse();
        assertThat(section("A", new SlotRow("1", 10)).capacity()).isEqualTo(10);
        assertThat(mixed.slotCount()).isEqualTo(10);
        assertThat(mixed.capacity()).isEqualTo(510);

        assertThat(Section.standing(saha, 1).capacity()).isOne();
        assertThat(Section.standing(saha, Section.MAX_STANDING).capacity()).isEqualTo(50_000);
        assertInvalid(() -> Section.standing(saha, 0), "INV-VAL-0031");
        assertInvalid(() -> Section.standing(saha, Section.MAX_STANDING + 1), "INV-VAL-0031");
        assertInvalid(() -> new Section(saha, List.of(), -1), "INV-VAL-0031");
        assertInvalid(() -> new Section(saha, List.of(new SlotRow("1", 1)), 5), "INV-VAL-0033");
    }

    /** Ayakta bölümler slot sınırına girmez: 20.000 slot ve yanında büyük bir saha. */
    @Test
    void standingPlacesAreNotSlots() {
        List<SlotRow> rows = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            rows.add(new SlotRow(String.valueOf(i), 200));
        }
        Resource arena =
                resource(new Section(new SectionCode("A"), rows), Section.standing(new SectionCode("SAHA"), 50_000));

        assertThat(arena.slotCount()).isEqualTo(Resource.MAX_SLOTS);
        assertThat(arena.capacity()).isEqualTo(70_000);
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

    /** Sınırlar tam değerde: 1 ve 200 slotlu sıra geçerli, 0 ve 201 değil. */
    @Test
    void aRowHasBetweenOneAndTwoHundredSlots() {
        assertThat(new SlotRow("1", 1).slots()).isEqualTo(1);
        assertThat(new SlotRow("1", SlotRow.MAX_SLOTS).slots()).isEqualTo(200);
        assertInvalid(() -> new SlotRow("1", 0), "INV-VAL-0010");
        assertInvalid(() -> new SlotRow("1", SlotRow.MAX_SLOTS + 1), "INV-VAL-0010");
    }

    /** 100 sıra x 200 slot = 20.000 geçerli; bir slot daha fazlası değil. */
    @Test
    void aResourceHasAtMostTwentyThousandSlots() {
        List<SlotRow> rows = new ArrayList<>();
        for (int row = 1; row <= 100; row++) {
            rows.add(new SlotRow(String.valueOf(row), SlotRow.MAX_SLOTS));
        }
        Section full = new Section(new SectionCode("A"), rows);

        assertThat(resource(full).slotCount()).isEqualTo(Resource.MAX_SLOTS);
        assertInvalid(() -> resource(full, section("B", new SlotRow("1", 1))), "INV-VAL-0011");
    }

    @Test
    void codesAndLabelsHaveAFormat() {
        assertThat(new SectionCode("VIP-1")).hasToString("VIP-1");
        assertInvalid(() -> new SectionCode("a"), "INV-VAL-0019");
        assertInvalid(() -> new SectionCode("A:B"), "INV-VAL-0019");
        assertInvalid(() -> new SectionCode("-A"), "INV-VAL-0019");
        assertInvalid(() -> new SectionCode(String.join("", Collections.nCopies(17, "A"))), "INV-VAL-0019");
        assertInvalid(() -> new SlotRow("1 A", 1), "INV-VAL-0020");
        assertInvalid(() -> new SlotRow("123456789", 1), "INV-VAL-0020");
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
        assertThat(new SlotId(value)).hasToString(value.toString());
    }
    /** ADR-0037: slotsuz kaynak kiralama koşuluyla olur; ikisi de yoksa 400. */
    @Test
    void aSlotlessResourceNeedsRentalTerms() {
        Resource room = Resource.define(
                ResourceId.newId(0), ORHAN, "Oda", List.of(), Duration.ZERO, RentalTermsTest.MEETING_ROOM);

        assertThat(room.slotCount()).isZero();
        assertThat(room.rental()).isEqualTo(RentalTermsTest.MEETING_ROOM);
        assertThat(room.requireRentable()).isEqualTo(RentalTermsTest.MEETING_ROOM);
        assertInvalid(
                () -> Resource.define(ResourceId.newId(0), ORHAN, "Oda", List.of(), Duration.ZERO, null),
                "INV-VAL-0007");
    }

    /** ADR-0037: slotlu etkinlik slotsuz kaynakta açılmaz; kiralama koşulu olmayan kaynak doğrudan kiralanmaz. */
    @Test
    void slotsAndRentalAreRequiredWhereUsed() {
        Resource room = Resource.define(
                ResourceId.newId(0), ORHAN, "Oda", List.of(), Duration.ZERO, RentalTermsTest.MEETING_ROOM);

        assertRejected(room::requireSlots, Reason.CONFLICT, "INV-BUS-0015");
        assertRejected(ARENA::requireRentable, Reason.CONFLICT, "INV-BUS-0014");
        assertThatNoException().isThrownBy(ARENA::requireSlots);
    }
}
