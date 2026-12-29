package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir etkinliğin API görünümü. Domain nesnesi doğrudan JSON'a çevrilmez.
 *
 * @param prices bölüm başına fiyat, bölüm koduna göre sıralı (ADR-0031). Kapasite yok: kaynağın slot sayısı
 *     ({@code GET /api/v1/resources/{resourceId}}).
 * @param version tek etkinlik yanıtlarında {@code ETag} başlığının değeri (ADR-0028). Listede başlık yok; istemci
 *     sürümü buradan okur ve {@code If-Match: "<version>"} olarak gönderir.
 */
record EventResponse(
        UUID id,
        UUID providerId,
        String name,
        UUID resourceId,
        Instant startsAt,
        Instant endsAt,
        List<SectionPriceResponse> prices,
        EventStatus status,

        @Schema(description = "Sürüm: her değişiklikte bir artar. If-Match'e tırnak içinde yazılır, ör. \"3\".")
        long version,

        @Schema(description = "Genel satış başlangıcı (ADR-0105); yoksa yayınlanınca açık.") @Nullable
        Instant saleOpensAt) {

    static EventResponse from(Event event) {
        return new EventResponse(
                event.id().value(),
                event.providerId().value(),
                event.name(),
                event.resourceId().value(),
                event.startsAt(),
                event.endsAt(),
                event.prices().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry ->
                                new SectionPriceResponse(entry.getKey().value(), PriceResponse.from(entry.getValue())))
                        .toList(),
                event.status(),
                event.version(),
                event.saleOpensAt());
    }

    record SectionPriceResponse(@Schema(example = "A") String section, PriceResponse price) {}
}
