package com.reservation.notification.domain;

/** İptalin nedeni (ADR-0094): bildirimin cümlesi buna göre. booking'in nedenlerinin aynısı. */
public enum CancellationReason {
    CUSTOMER,
    EVENT_CANCELLED,
    RESOURCE_CLOSED
}
