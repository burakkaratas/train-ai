package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.Occupation.Kind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Kaynağın programı (ADR-0036, ADR-0037): istenen aralıkla kesişen yayınlanmış etkinlikler ve süresi geçmemiş doğrudan
 * tutmalar, başlangıca göre.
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
                                occupation.kind(),
                                eventId(occupation.eventId()),
                                occupation.eventName(),
                                occupation.booked().start(),
                                occupation.booked().end(),
                                occupation.occupied().end()))
                        .toList());
    }

    private static @Nullable UUID eventId(@Nullable EventId id) {
        return id == null ? null : id.value();
    }

    /**
     * Programdaki bir satır: bir etkinlik ({@code EVENT}) ya da bir doğrudan tutma ({@code HOLD}) ya da satılmış bir
     * kiralama ({@code SOLD}, ADR-0042). Tutanın ve alanın kim olduğu yazılmaz.
     *
     * @param eventId etkinliğin kimliği; tutmada yok
     * @param name etkinliğin adı; tutmada yok
     * @param occupiedUntil kaynağın yeniden boşaldığı an: bitiş ve hazırlık süresi. Sonraki etkinlik ya da kiralama en
     *     erken bu anda başlar.
     */
    record Entry(
            Kind kind,
            @Nullable UUID eventId,
            @Nullable String name,
            Instant startsAt,
            Instant endsAt,
            Instant occupiedUntil) {}
}
