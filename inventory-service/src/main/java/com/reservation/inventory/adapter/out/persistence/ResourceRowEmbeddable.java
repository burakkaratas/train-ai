package com.reservation.inventory.adapter.out.persistence;

import jakarta.persistence.Embeddable;
import org.jspecify.annotations.Nullable;

/**
 * {@code resource_row} satırı; kaynaktaki yeri {@code position} sütununda ({@code @OrderColumn}). Satır ya numaralı bir
 * sıradır ({@code label} ve {@code slots}) ya da ayakta bir bölümdür ({@code capacity}, ADR-0040); tablodaki kısıt
 * ikisinin karışmasına izin vermez.
 */
@Embeddable
record ResourceRowEmbeddable(
        String section,
        @Nullable String label,
        @Nullable Short slots,
        @Nullable Integer capacity) {

    static ResourceRowEmbeddable numbered(String section, String label, int slots) {
        return new ResourceRowEmbeddable(section, label, (short) slots, null);
    }

    static ResourceRowEmbeddable standing(String section, int capacity) {
        return new ResourceRowEmbeddable(section, null, null, capacity);
    }
}
