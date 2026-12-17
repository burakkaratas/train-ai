package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Occupation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Kaynağın programı (ADR-0036): istenen aralıkla kesişen yayınlanmış etkinlikler, başlangıca göre.
 *
 * @param from istenen aralığın başı (dahil)
 * @param to istenen aralığın sonu (hariç)
 */
record ScheduleResponse(UUID resourceId, Instant from, Instant to, List<Entry> entries) {

    static ScheduleResponse from(UUID resourceId, Instant from, Instant to, List<Occupation> occupations) {
        return new ScheduleResponse(
                resourceId,
                from,
                to,
                occupations.stream()
                        .map(occupation -> new Entry(
                                occupation.eventId().value(),
                                occupation.eventName(),
                                occupation.event().start(),
                                occupation.event().end(),
                                occupation.occupied().end()))
                        .toList());
    }

    /**
     * Programdaki bir etkinlik.
     *
     * @param occupiedUntil kaynağın yeniden boşaldığı an: bitiş ve hazırlık süresi. Sonraki etkinlik en erken bu anda
     *     başlar.
     */
    record Entry(UUID eventId, String name, Instant startsAt, Instant endsAt, Instant occupiedUntil) {}
}
