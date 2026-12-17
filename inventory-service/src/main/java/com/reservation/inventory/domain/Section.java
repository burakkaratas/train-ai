package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Kaynağın bir bölümü (ADR-0034, ADR-0040). İki türü var:
 *
 * <ul>
 *   <li><b>Numaralı:</b> sıraları ve slotları var, kaynaktaki sırasıyla; slot seçilerek tutulur (birim). Aynı bölümde
 *       aynı adlı iki sıra olmaz.
 *   <li><b>Ayakta:</b> sırası yok, yalnızca kapasitesi var ({@link #standing}); havuzdan adet tutulur (adet). Saha,
 *       yoga dersi, otopark.
 * </ul>
 *
 * <p>Bir bölüm ikisinden biridir: hem sırası hem kapasitesi olan bölüm olmaz.
 *
 * @param standingCapacity ayakta bölümün kapasitesi; numaralı bölümde 0
 */
public record Section(SectionCode code, List<SlotRow> rows, int standingCapacity) {

    /** Ayakta bir bölümün en fazla kapasitesi. */
    public static final int MAX_STANDING = 50_000;

    public Section {
        rows = List.copyOf(rows);
        if (rows.isEmpty() && standingCapacity == 0) {
            throw new ValidationException("INV-VAL-0017", code);
        }
        if (!rows.isEmpty() && standingCapacity != 0) {
            throw new ValidationException("INV-VAL-0033", code);
        }
        if (standingCapacity < 0 || standingCapacity > MAX_STANDING) {
            throw new ValidationException("INV-VAL-0031", standingCapacity, MAX_STANDING);
        }
        Set<String> labels = new HashSet<>();
        for (SlotRow row : rows) {
            if (!labels.add(row.label())) {
                throw new ValidationException("INV-VAL-0009", code, row.label());
            }
        }
    }

    /** Numaralı bölüm. */
    public Section(SectionCode code, List<SlotRow> rows) {
        this(code, rows, 0);
    }

    /** Ayakta bölüm: sırası yok, {@code capacity} kişilik bir havuz. */
    public static Section standing(SectionCode code, int capacity) {
        if (capacity < 1) {
            throw new ValidationException("INV-VAL-0031", capacity, MAX_STANDING);
        }
        return new Section(code, List.of(), capacity);
    }

    public boolean isStanding() {
        return standingCapacity > 0;
    }

    /** Numaralı slotların sayısı; ayakta bölümde 0. */
    public int slotCount() {
        return rows.stream().mapToInt(SlotRow::slots).sum();
    }

    /** Bölüme kaç kişi girer: numaralıda slot sayısı, ayaktada kapasite. */
    public int capacity() {
        return isStanding() ? standingCapacity : slotCount();
    }
}
