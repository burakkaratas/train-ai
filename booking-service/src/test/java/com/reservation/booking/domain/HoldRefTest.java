package com.reservation.booking.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class HoldRefTest {

    static final UUID HOLD = UUID.randomUUID();
    static final UUID EVENT = UUID.randomUUID();
    static final UUID RESOURCE = UUID.randomUUID();

    @Test
    void eachKindTakesItsOwnAddress() {
        assertThat(HoldRef.of(HoldKind.SLOT, HOLD, EVENT, null, null)).isEqualTo(new HoldRef.Slot(EVENT, HOLD));
        assertThat(HoldRef.of(HoldKind.QUANTITY, HOLD, EVENT, "SAHA", null))
                .isEqualTo(new HoldRef.Quantity(EVENT, "SAHA", HOLD));
        assertThat(HoldRef.of(HoldKind.RANGE, HOLD, null, null, RESOURCE)).isEqualTo(new HoldRef.Range(RESOURCE, HOLD));
        assertThat(new HoldRef.Slot(EVENT, HOLD).kind()).isEqualTo(HoldKind.SLOT);
        assertThat(new HoldRef.Quantity(EVENT, "SAHA", HOLD).kind()).isEqualTo(HoldKind.QUANTITY);
        assertThat(new HoldRef.Range(RESOURCE, HOLD).kind()).isEqualTo(HoldKind.RANGE);
    }

    @Test
    void aMissingOrExtraFieldIsRejected() {
        rejected(HoldKind.SLOT, null, null, null);
        rejected(HoldKind.SLOT, EVENT, "SAHA", null);
        rejected(HoldKind.SLOT, EVENT, null, RESOURCE);
        rejected(HoldKind.QUANTITY, null, "SAHA", null);
        rejected(HoldKind.QUANTITY, EVENT, null, null);
        rejected(HoldKind.QUANTITY, EVENT, "SAHA", RESOURCE);
        rejected(HoldKind.RANGE, null, null, null);
        rejected(HoldKind.RANGE, EVENT, null, RESOURCE);
        rejected(HoldKind.RANGE, null, "SAHA", RESOURCE);
    }

    @Test
    void theSectionCodeFollowsTheInventoryRule() {
        assertThat(new HoldRef.Quantity(EVENT, "A-1", HOLD).section()).isEqualTo("A-1");
        assertThat(new HoldRef.Quantity(EVENT, "ABCDEFGHIJKLMNOP", HOLD).section())
                .hasSize(16);
        for (String invalid : new String[] {"saha", "-A", "ABCDEFGHIJKLMNOPQ", ""}) {
            assertThatThrownBy(() -> new HoldRef.Quantity(EVENT, invalid, HOLD))
                    .isInstanceOfSatisfying(
                            ValidationException.class,
                            failed -> assertThat(failed.code()).isEqualTo("BKG-VAL-0002"));
        }
    }

    private static void rejected(
            HoldKind kind, @Nullable UUID event, @Nullable String section, @Nullable UUID resource) {
        assertThatThrownBy(() -> HoldRef.of(kind, HOLD, event, section, resource))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        failed -> assertThat(failed.code()).isEqualTo("BKG-VAL-0001"));
    }
}
