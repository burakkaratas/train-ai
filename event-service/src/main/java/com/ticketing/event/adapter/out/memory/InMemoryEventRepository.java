package com.ticketing.event.adapter.out.memory;

import com.ticketing.event.application.port.out.EventRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Bellek içi etkinlik deposu. {@link ConcurrentSkipListMap}: thread güvenli ve anahtara göre sıralı, yani
 * {@code findAfter} bir "keyset" sorgusudur ({@code WHERE id > :after ORDER BY id LIMIT :limit}).
 *
 * <p>Dikkat: {@link UUID#compareTo} bitleri işaretli (signed) {@code long} olarak karşılaştırır; PostgreSQL ise
 * UUID'leri bayt bayt, işaretsiz sıralar. UUID v7'nin zaman kısmı bugünkü tarihlerde işaret bitine ulaşmadığı için
 * milisaniyeler arası sıra aynıdır, ama aynı milisaniyedeki kimliklerin sırası farklı olabilir. step-02'de cursor
 * sırası veritabanının sırasına göre yeniden doğrulanacak.
 *
 * <p>{@code public}: uygulama katmanının testleri bu sınıfı sahte (fake) depo olarak kullanır; Mockito gerekmez.
 */
@Repository
public class InMemoryEventRepository implements EventRepository {

    private final ConcurrentNavigableMap<UUID, Event> events = new ConcurrentSkipListMap<>();

    @Override
    public Event save(Event event) {
        events.put(event.id().value(), event);
        return event;
    }

    @Override
    public Optional<Event> findById(EventId id) {
        return Optional.ofNullable(events.get(id.value()));
    }

    @Override
    public List<Event> findAfter(@Nullable EventId after, int limit, Requester viewer) {
        var tail = after == null ? events : events.tailMap(after.value(), false);
        return tail.values().stream()
                .filter(event -> event.isVisibleTo(viewer))
                .limit(limit)
                .toList();
    }
}
