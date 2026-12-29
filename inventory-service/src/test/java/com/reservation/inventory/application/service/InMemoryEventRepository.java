package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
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

    /** Gerçek depo gibi: alan değiştiyse sürüm bir artar, değişmediyse aynı kalır (ADR-0028). */
    @Override
    public Event update(Event event) {
        Event stored = events.get(event.id().value());
        if (stored == null) {
            throw new IllegalStateException("etkinlik yok: " + event.id());
        }
        Event saved = withVersion(event, stored.version());
        if (!saved.equals(stored)) {
            saved = withVersion(event, stored.version() + 1);
        }
        events.put(event.id().value(), saved);
        return saved;
    }

    /** Kilit yok: bu sahte depo tek thread'lidir. Gerçek kilit {@code EventConcurrencyIT}'de. */
    @Override
    public Optional<Event> findForUpdate(EventId id) {
        return findById(id);
    }

    private static Event withVersion(Event event, long version) {
        return new Event(
                event.id(),
                event.providerId(),
                event.name(),
                event.resourceId(),
                event.startsAt(),
                event.endsAt(),
                event.prices(),
                event.status(),
                version,
                event.saleOpensAt());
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

    @Override
    public List<Event> findOwnedBefore(@Nullable EventId before, int limit, ProviderId owner) {
        var head = before == null ? events : events.headMap(before.value(), false);
        return head.descendingMap().values().stream()
                .filter(event -> event.providerId().equals(owner))
                .limit(limit)
                .toList();
    }
}
