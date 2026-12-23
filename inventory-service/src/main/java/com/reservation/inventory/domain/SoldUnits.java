package com.reservation.inventory.domain;

import com.reservation.platform.error.SystemException;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Bir satışta satılan, ayırma türüne göre (ADR-0039): doluluk raporunun payı (ADR-0083). Fiyat ve tutan burada değil:
 * onlar satışın kendisinde ({@link Sale}). Satılan boş olamaz; olursa satış kaydı bozuktur ({@code INV-SYS-0003}).
 */
public sealed interface SoldUnits {

    /** Etkinlikte adlı slotlar, bölüm başına sayı; bir tutma birden çok bölüme yayılabilir. */
    record Slots(EventId event, SortedMap<SectionCode, Integer> bySection) implements SoldUnits {

        public Slots {
            Objects.requireNonNull(event, "event");
            bySection = new TreeMap<>(Objects.requireNonNull(bySection, "bySection"));
            if (bySection.isEmpty() || bySection.values().stream().anyMatch(units -> units < 1)) {
                throw new SystemException("INV-SYS-0003", null, bySection);
            }
        }

        public static Slots of(EventId event, Map<SectionCode, Integer> bySection) {
            return new Slots(event, new TreeMap<>(bySection));
        }
    }

    /** Ayakta bölümden adet. */
    record Quantity(EventId event, SectionCode section, int quantity) implements SoldUnits {

        public Quantity {
            Objects.requireNonNull(event, "event");
            Objects.requireNonNull(section, "section");
            if (quantity < 1) {
                throw new SystemException("INV-SYS-0003", null, quantity);
            }
        }
    }

    /** Kaynakta zaman aralığı. */
    record Range(ResourceId resource, TimeRange range) implements SoldUnits {

        public Range {
            Objects.requireNonNull(resource, "resource");
            Objects.requireNonNull(range, "range");
        }
    }
}
