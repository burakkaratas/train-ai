package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.inventory.QuantitySold;
import com.reservation.events.inventory.RangeSold;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.inventory.SectionUnits;
import com.reservation.events.inventory.SlotsSold;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.SaleChange;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** inventory'nin satış olayından değişikliğe (ADR-0083): satılan türüne göre, satılamayan atlanır; geri alınan sıfırlanır (ADR-0094). */
class SaleEventMapperTest {

    static final Instant AT = Instant.parse("2026-12-20T10:00:00Z");
    static final UUID BOOKING = UUID.fromString("0193f0a0-0000-7000-8000-0000000000b6");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final UUID EVENT = UUID.fromString("0193f0a0-0000-7000-8000-0000000000c6");
    static final UUID RESOURCE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000f7");
    static final UUID MESSAGE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000e6");
    static final Instant START = Instant.parse("2026-12-24T18:00:00Z");
    static final Instant END = Instant.parse("2026-12-24T20:00:00Z");

    @Test
    void slotsAreSoldPerSection() {
        SaleChange change = SaleEventMapper.change(
                sold(new SlotsSold(EVENT.toString(), List.of(new SectionUnits("A", 2), new SectionUnits("B", 1))))
                        .build());

        assertThat(change)
                .isEqualTo(new SaleChange(
                        PROVIDER,
                        BOOKING,
                        AllocationKind.SLOT,
                        EVENT,
                        null,
                        List.of(new SaleChange.SoldSection("A", 2), new SaleChange.SoldSection("B", 1)),
                        null,
                        null,
                        AT,
                        MESSAGE));
    }

    @Test
    void aQuantityIsOneSection() {
        SaleChange change = SaleEventMapper.change(
                sold(new QuantitySold(EVENT.toString(), "FLOOR", 4)).build());

        assertThat(change)
                .isEqualTo(new SaleChange(
                        PROVIDER,
                        BOOKING,
                        AllocationKind.QUANTITY,
                        EVENT,
                        null,
                        List.of(new SaleChange.SoldSection("FLOOR", 4)),
                        null,
                        null,
                        AT,
                        MESSAGE));
    }

    @Test
    void aRangeHasNoSectionButItsTimes() {
        SaleChange change = SaleEventMapper.change(
                sold(new RangeSold(RESOURCE.toString(), START, END)).build());

        assertThat(change)
                .isEqualTo(new SaleChange(
                        PROVIDER, BOOKING, AllocationKind.RANGE, null, RESOURCE, List.of(), START, END, AT, MESSAGE));
    }

    /** Geri alınan satış (ADR-0094): aynı satırlar birim 0 ve aralıksız; {@code ReplacingMergeTree} satılanı ezer. */
    @Test
    void aReleasedSaleIsWrittenWithZeroUnitsAndNoTimes() {
        assertThat(SaleEventMapper.change(sold(new QuantitySold(EVENT.toString(), "FLOOR", 4))
                        .setType(SaleEventType.RELEASED)
                        .build()))
                .isEqualTo(new SaleChange(
                        PROVIDER,
                        BOOKING,
                        AllocationKind.QUANTITY,
                        EVENT,
                        null,
                        List.of(new SaleChange.SoldSection("FLOOR", 0)),
                        null,
                        null,
                        AT,
                        MESSAGE));
        assertThat(SaleEventMapper.change(sold(new SlotsSold(EVENT.toString(), List.of(new SectionUnits("A", 2))))
                        .setType(SaleEventType.RELEASED)
                        .build()))
                .extracting(SaleChange::sections)
                .isEqualTo(List.of(new SaleChange.SoldSection("A", 0)));
        assertThat(SaleEventMapper.change(sold(new RangeSold(RESOURCE.toString(), START, END))
                        .setType(SaleEventType.RELEASED)
                        .build()))
                .isEqualTo(new SaleChange(
                        PROVIDER, BOOKING, AllocationKind.RANGE, null, RESOURCE, List.of(), null, null, AT, MESSAGE));
    }

    /** Tekrar gelen geri almanın olayı birimsiz: ilk olay düşmüştü, değişiklik yok. Reddedilen geri alma da yok. */
    @Test
    void aReleaseWithoutUnitsAndARejectedReleaseChangeNothing() {
        assertThat(SaleEventMapper.change(event(SaleEventType.RELEASED)
                        .setProviderId(PROVIDER.toString())
                        .build()))
                .isNull();
        assertThat(SaleEventMapper.change(event(SaleEventType.RELEASE_REJECTED)
                        .setRejection("INV-BUS-0021")
                        .build()))
                .isNull();
    }

    /** Satılamayan satış okuma modelinde satış değil; tanınmayan tür şema evrimi. İkisi de atlanır. */
    @Test
    void onlySalesAreWritten() {
        assertThat(SaleEventMapper.change(event(SaleEventType.REJECTED)
                        .setRejection("INV-BUS-0012")
                        .build()))
                .isNull();
        assertThat(SaleEventMapper.change(event(SaleEventType.UNKNOWN).build())).isNull();
    }

    /** step-14.6'dan önceki satış sağlayıcısız ve satılansız: kapsamlanamaz, sayılamaz ({@code RPT-SYS-0001}). */
    @Test
    void aSaleWithoutTheProviderOrWhatWasSoldCannotBeWritten() {
        assertMissing(
                sold(new QuantitySold(EVENT.toString(), "FLOOR", 4))
                        .setProviderId(null)
                        .build(),
                "providerId");
        assertMissing(
                event(SaleEventType.SOLD).setProviderId(PROVIDER.toString()).build(), "sold");
    }

    private static void assertMissing(SaleEvent event, String field) {
        assertThatThrownBy(() -> SaleEventMapper.change(event)).isInstanceOfSatisfying(SystemException.class, e -> {
            assertThat(e.code()).isEqualTo("RPT-SYS-0001");
            assertThat(e.args()).first().isEqualTo(field);
        });
    }

    static SaleEvent.Builder sold(Object sold) {
        return event(SaleEventType.SOLD).setProviderId(PROVIDER.toString()).setSold(sold);
    }

    static SaleEvent.Builder event(SaleEventType type) {
        return SaleEvent.newBuilder()
                .setEventId(MESSAGE.toString())
                .setType(type)
                .setOccurredAt(AT)
                .setBookingId(BOOKING.toString())
                .setPaymentId(UUID.randomUUID().toString())
                .setHoldId(UUID.randomUUID().toString());
    }
}
