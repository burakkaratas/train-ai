package com.reservation.reporting.domain;

/** Etkinliğin katalogdaki durumu (inventory'nin durumlarının aynısı). Doluluk yalnızca {@link #PUBLISHED}'ı sayar. */
public enum CatalogStatus {
    DRAFT,
    PUBLISHED,
    CANCELLED
}
