package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.EventQueries.EventPage;
import com.reservation.inventory.domain.EventId;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir sayfa etkinlik.
 *
 * @param next sonraki sayfa için {@code after} değeri; son sayfada {@code null}
 */
record EventPageResponse(
        List<EventResponse> items, @Nullable UUID next) {

    static EventPageResponse from(EventPage page) {
        EventId next = page.next();
        return new EventPageResponse(
                page.items().stream().map(EventResponse::from).toList(), next == null ? null : next.value());
    }
}
