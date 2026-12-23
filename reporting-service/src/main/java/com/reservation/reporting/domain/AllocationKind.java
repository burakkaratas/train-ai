package com.reservation.reporting.domain;

/** Ne ayrıldı (ADR-0039): etkinlikte adlı slotlar, bir bölümde adet, bir kaynağın zaman aralığı. */
public enum AllocationKind {
    SLOT,
    QUANTITY,
    RANGE
}
