package com.ticketing.event.adapter.in.web;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bir etkinliğin API görünümü. Domain nesnesi doğrudan JSON'a çevrilmez.
 *
 * @param prices bölüm başına fiyat, bölüm koduna göre sıralı (ADR-0031). Kapasite yok: salonun koltuk sayısı
 *     ({@code GET /api/v1/venues/{venueId}}).
 * @param version tek etkinlik yanıtlarında {@code ETag} başlığının değeri (ADR-0028). Listede başlık yok; istemci
 *     sürümü buradan okur ve {@code If-Match: "<version>"} olarak gönderir.
 */
record EventResponse(
        UUID id,
        UUID organizerId,
        String name,
        UUID venueId,
        Instant startsAt,
        List<SectionPriceResponse> prices,
        EventStatus status,

        @Schema(description = "Sürüm: her değişiklikte bir artar. If-Match'e tırnak içinde yazılır, ör. \"3\".")
        long version) {

    static EventResponse from(Event event) {
        return new EventResponse(
                event.id().value(),
                event.organizerId().value(),
                event.name(),
                event.venueId().value(),
                event.startsAt(),
                event.prices().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry ->
                                new SectionPriceResponse(entry.getKey().value(), PriceResponse.from(entry.getValue())))
                        .toList(),
                event.status(),
                event.version());
    }

    record SectionPriceResponse(@Schema(example = "A") String section, PriceResponse price) {}
}
