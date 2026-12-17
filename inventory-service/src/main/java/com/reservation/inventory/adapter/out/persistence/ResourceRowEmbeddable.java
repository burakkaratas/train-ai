package com.reservation.inventory.adapter.out.persistence;

import jakarta.persistence.Embeddable;

/** {@code resource_row} satırı; kaynaktaki yeri {@code position} sütununda ({@code @OrderColumn}). */
@Embeddable
record ResourceRowEmbeddable(String section, String label, short slots) {}
