package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Pool;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bellek içi, sahte havuz deposu: havuzları kaynağın ayakta bölümlerinden kurar, tablo tutmalarını saklar ve süresini
 * okurken denetler. Gerçek depodaki satır kilidi ({@code FOR UPDATE}) burada {@code synchronized}: {@code
 * JdbcEventPoolRepositoryIT}.
 */
class InMemoryEventPoolRepository implements EventPoolRepository {

    record Key(EventId event, SectionCode section) {}

    private final ResourceRepository resources;
    private final Map<Key, Integer> capacities = new ConcurrentHashMap<>();
    private final Map<HoldId, QuantityHold> holds = new ConcurrentHashMap<>();

    InMemoryEventPoolRepository(ResourceRepository resources) {
        this.resources = resources;
    }

    @Override
    public int createFor(Event event) {
        int created = 0;
        for (Section section :
                resources.findById(event.resourceId()).orElseThrow().sections()) {
            if (section.isStanding()) {
                capacities.put(new Key(event.id(), section.code()), section.capacity());
                created++;
            }
        }
        return created;
    }

    @Override
    public Optional<Pool> find(EventId event, SectionCode section, Instant now) {
        Integer capacity = capacities.get(new Key(event, section));
        return capacity == null
                ? Optional.empty()
                : Optional.of(new Pool(section, capacity, 0, held(event, section, now)));
    }

    @Override
    public synchronized int holdInDatabase(QuantityHold hold, Instant now) {
        int capacity = Objects.requireNonNull(capacities.get(new Key(hold.eventId(), hold.section())), "pool");
        int available = capacity - held(hold.eventId(), hold.section(), now);
        if (available >= hold.quantity()) {
            holds.put(hold.id(), hold);
        }
        return available;
    }

    @Override
    public Optional<QuantityHold> findHeldInDatabase(EventId event, SectionCode section, HoldId id, Instant now) {
        return Optional.ofNullable(holds.get(id))
                .filter(hold -> hold.eventId().equals(event) && hold.section().equals(section))
                .filter(hold -> hold.expiresAt().isAfter(now));
    }

    @Override
    public void releaseInDatabase(HoldId id) {
        holds.remove(id);
    }

    @Override
    public int purgeExpiredHolds(Instant now) {
        int before = holds.size();
        holds.values().removeIf(hold -> !hold.expiresAt().isAfter(now));
        return before - holds.size();
    }

    /** Tablodaki tutmaların sayısı (süresi geçenler dahil): tutmanın nereye yazıldığını denetlemek için. */
    int storedHolds() {
        return holds.size();
    }

    private int held(EventId event, SectionCode section, Instant now) {
        return holds.values().stream()
                .filter(hold -> hold.eventId().equals(event) && hold.section().equals(section))
                .filter(hold -> hold.expiresAt().isAfter(now))
                .mapToInt(QuantityHold::quantity)
                .sum();
    }
}
