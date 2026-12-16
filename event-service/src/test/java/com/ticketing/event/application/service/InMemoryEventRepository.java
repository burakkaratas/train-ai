package com.ticketing.event.application.service;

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

/**
 * Bellek içi, sahte (fake) etkinlik deposu: {@link EventServiceTest} use case'leri veritabanısız, milisaniyede sınar.
 * Uygulamanın gerçek deposu PostgreSQL'dedir ({@code adapter.out.persistence}, ADR-0024); bu sınıf yalnızca test
 * kodundadır, uygulamaya girmez.
 *
 * <p>{@link ConcurrentSkipListMap}: anahtara göre sıralı, yani {@code findAfter} bir "keyset" sorgusudur
 * ({@code WHERE id > :after ORDER BY id LIMIT :limit}).
 *
 * <p>Sıra PostgreSQL'inkiyle aynıdır, ama yalnızca UUID v7 için: {@link UUID#compareTo} iki yarıyı işaretli (signed)
 * {@code long} olarak, PostgreSQL ise işaretsiz karşılaştırır. UUID v7'de iki yarının işaret biti de sabittir (zamanın
 * en üst biti 0, variant biti 1), sonuç değişmez. Rastgele UUID v4'te (Keycloak'taki kullanıcı kimlikleri) sıralar
 * ayrılır: bu sahte depo kullanıcı kimliğine göre sıralamamalı. Ölçüm: {@code UuidOrderIT} (ADR-0025).
 */
class InMemoryEventRepository implements EventRepository {

    private final ConcurrentNavigableMap<UUID, Event> events = new ConcurrentSkipListMap<>();

    @Override
    public void add(Event event) {
        if (events.putIfAbsent(event.id().value(), event) != null) {
            throw new IllegalStateException("etkinlik zaten var: " + event.id());
        }
    }

    @Override
    public void update(Event event) {
        if (events.replace(event.id().value(), event) == null) {
            throw new IllegalStateException("etkinlik yok: " + event.id());
        }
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
