package com.reservation.booking.domain;

/** Tutmanın ayırma türü (ADR-0034): numaralı slot, bölümden adet ya da kaynakta zaman aralığı. */
public enum HoldKind {
    SLOT,
    QUANTITY,
    RANGE
}
