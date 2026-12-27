package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tutmanın içeriği, müşterinin okuyacağı biçimde (ADR-0099): hangi yerler, kaç adet, hangi aralık. Teklifle booking'e
 * gider; satıştan ya da süresinden sonra tutma silinse de rezervasyon ne alındığını gösterir.
 */
public sealed interface HeldItems {

    /** Slotların kaynaktaki yeri, tutmadaki sırayla. */
    record Slots(List<SlotPosition> positions) implements HeldItems {

        public Slots {
            positions = List.copyOf(positions);
        }
    }

    /** Ayakta bölümden adet. */
    record Quantity(int quantity) implements HeldItems {}

    /** Kiralanan aralık; kaynağın hazırlık süresi dahil değil. */
    record Range(TimeRange range) implements HeldItems {

        public Range {
            Objects.requireNonNull(range, "range");
        }
    }

    /** Bir slotun yeri: bölüm, sıra, numara. */
    record SlotPosition(SectionCode section, String row, int number) {}

    /** {@code found} tutmanın slotlarının tablodaki hâli; birinin eksikliği {@code INV-VAL-0023}. */
    static HeldItems of(SlotHold hold, List<EventSlot> found) {
        Map<SlotId, EventSlot> byId = found.stream().collect(Collectors.toMap(EventSlot::id, Function.identity()));
        return new Slots(hold.slots().stream()
                .map(id -> {
                    EventSlot slot = byId.get(id);
                    if (slot == null) {
                        throw new ValidationException("INV-VAL-0023", id);
                    }
                    return new SlotPosition(slot.section(), slot.row(), slot.number());
                })
                .toList());
    }
}
