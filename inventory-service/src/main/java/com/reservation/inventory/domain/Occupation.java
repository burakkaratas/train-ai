package com.reservation.inventory.domain;

import java.util.Objects;

/**
 * Kaynağın programındaki bir satır (ADR-0036): bir yayınlanmış etkinlik, kendi aralığı ve kaynağı kapladığı aralık
 * (etkinlik ve ardından hazırlık süresi).
 */
public record Occupation(EventId eventId, String eventName, TimeRange event, TimeRange occupied) {

    public Occupation {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventName, "eventName");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(occupied, "occupied");
    }
}
