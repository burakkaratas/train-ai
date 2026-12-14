package com.ticketing.event.adapter.in.web;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventStatus;
import java.time.Instant;
import java.util.UUID;

/** Bir etkinliğin API görünümü. Domain nesnesi doğrudan JSON'a çevrilmez. */
record EventResponse(
        UUID id, UUID organizerId, String name, String venue, Instant startsAt, int capacity, EventStatus status) {

    static EventResponse from(Event event) {
        return new EventResponse(
                event.id().value(),
                event.organizerId().value(),
                event.name(),
                event.venue(),
                event.startsAt(),
                event.capacity(),
                event.status());
    }
}
