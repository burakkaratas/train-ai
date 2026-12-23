package com.reservation.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.SystemException;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** Satılan boş olamaz (ADR-0083): en az bir birim, yoksa satış kaydı bozuk ({@code INV-SYS-0003}). */
class SoldUnitsTest {

    static final EventId EVENT = new EventId(UUID.randomUUID());
    static final SectionCode FLOOR = new SectionCode("FLOOR");

    @Test
    void oneUnitIsASale() {
        assertThat(new SoldUnits.Quantity(EVENT, FLOOR, 1).quantity()).isEqualTo(1);
        assertThat(SoldUnits.Slots.of(EVENT, Map.of(FLOOR, 1)).bySection()).containsEntry(FLOOR, 1);
    }

    @Test
    void nothingSoldIsABrokenSale() {
        assertBroken(() -> new SoldUnits.Quantity(EVENT, FLOOR, 0));
        assertBroken(() -> SoldUnits.Slots.of(EVENT, Map.of(FLOOR, 0)));
        assertBroken(() -> SoldUnits.Slots.of(EVENT, Map.of()));
    }

    private static void assertBroken(ThrowingCallable sold) {
        assertThatThrownBy(sold)
                .isInstanceOfSatisfying(
                        SystemException.class, e -> assertThat(e.code()).isEqualTo("INV-SYS-0003"));
    }
}
