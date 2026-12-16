package com.ticketing.event.adapter.in.web;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * Bir etkinliğin API görünümü. Domain nesnesi doğrudan JSON'a çevrilmez.
 *
 * @param version tek etkinlik yanıtlarında {@code ETag} başlığının değeri (ADR-0028). Listede başlık yok; istemci
 *     sürümü buradan okur ve {@code If-Match: "<version>"} olarak gönderir.
 */
record EventResponse(
        UUID id,
        UUID organizerId,
        String name,
        String venue,
        Instant startsAt,
        int capacity,
        EventStatus status,

        @Schema(description = "Sürüm: her değişiklikte bir artar. If-Match'e tırnak içinde yazılır, ör. \"3\".")
        long version) {

    static EventResponse from(Event event) {
        return new EventResponse(
                event.id().value(),
                event.organizerId().value(),
                event.name(),
                event.venue(),
                event.startsAt(),
                event.capacity(),
                event.status(),
                event.version());
    }
}
