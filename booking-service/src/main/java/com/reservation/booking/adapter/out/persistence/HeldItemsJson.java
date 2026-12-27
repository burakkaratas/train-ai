package com.reservation.booking.adapter.out.persistence;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.reservation.booking.domain.HeldItems;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code booking.items} sütununun ({@code jsonb}, V13) biçimi: türün alanları dolu, diğerleri yazılmaz. Domain'den ayrı:
 * domain'de bir ad değişince saklanan satırlar okunamaz olmasın.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record HeldItemsJson(
        @Nullable List<Slot> slots,
        @Nullable Integer quantity,
        @Nullable Instant from,
        @Nullable Instant to) {

    record Slot(String section, String row, int number) {}

    static HeldItemsJson from(HeldItems items) {
        return switch (items) {
            case HeldItems.Slots slots ->
                new HeldItemsJson(
                        slots.positions().stream()
                                .map(slot -> new Slot(slot.section(), slot.row(), slot.number()))
                                .toList(),
                        null,
                        null,
                        null);
            case HeldItems.Quantity quantity -> new HeldItemsJson(null, quantity.quantity(), null, null);
            case HeldItems.Range range -> new HeldItemsJson(null, null, range.from(), range.to());
        };
    }

    @Nullable
    HeldItems toDomain() {
        if (slots != null) {
            return new HeldItems.Slots(slots.stream()
                    .map(slot -> new HeldItems.SlotPosition(slot.section(), slot.row(), slot.number()))
                    .toList());
        }
        if (quantity != null) {
            return new HeldItems.Quantity(quantity);
        }
        return from != null && to != null ? new HeldItems.Range(from, to) : null;
    }
}
