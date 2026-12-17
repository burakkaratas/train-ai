package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Kaynağın bir bölümü ve sıraları, kaynaktaki sırasıyla. Aynı bölümde aynı adlı iki sıra olmaz. */
public record Section(SectionCode code, List<SeatRow> rows) {

    public Section {
        rows = List.copyOf(rows);
        if (rows.isEmpty()) {
            throw new ValidationException("INV-VAL-0017", code);
        }
        Set<String> labels = new HashSet<>();
        for (SeatRow row : rows) {
            if (!labels.add(row.label())) {
                throw new ValidationException("INV-VAL-0009", code, row.label());
            }
        }
    }

    public int seatCount() {
        return rows.stream().mapToInt(SeatRow::seats).sum();
    }
}
