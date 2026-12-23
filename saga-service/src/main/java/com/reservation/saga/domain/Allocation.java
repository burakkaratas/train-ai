package com.reservation.saga.domain;

import java.util.UUID;

/** Rezervasyonun ayırdığı (ADR-0039): satış komutu bunu inventory'ye taşır. Her türde tutmanın kimliği var. */
public sealed interface Allocation {

    UUID holdId();

    /** Etkinlikte adlı slotlar. */
    record Slot(UUID eventId, UUID holdId) implements Allocation {}

    /** Etkinliğin bir bölümünde adet. */
    record Quantity(UUID eventId, String section, UUID holdId) implements Allocation {}

    /** Bir kaynağın zaman aralığı. */
    record Range(UUID resourceId, UUID holdId) implements Allocation {}
}
