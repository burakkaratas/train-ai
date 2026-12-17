package com.reservation.inventory.adapter.out.persistence;

import jakarta.persistence.Embeddable;

/** {@code venue_row} satırı; salondaki yeri {@code position} sütununda ({@code @OrderColumn}). */
@Embeddable
record VenueRowEmbeddable(String section, String label, short seats) {}
