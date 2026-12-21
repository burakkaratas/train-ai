package com.reservation.notification.domain;

import java.util.UUID;

/** Ne ayrıldı (ADR-0039): bildirimin metni ayırma türüne göre değişir. */
public sealed interface Allocation {

    /** Etkinlikte adlı yerler. */
    record Slot(UUID eventId) implements Allocation {}

    /** Etkinliğin bir bölümünde adet. */
    record Quantity(UUID eventId, String section) implements Allocation {}

    /** Bir kaynağın zaman aralığı. */
    record Range(UUID resourceId) implements Allocation {}
}
