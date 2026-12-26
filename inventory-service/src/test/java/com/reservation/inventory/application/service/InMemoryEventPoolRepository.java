package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Pool;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.QuantitySale;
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
    private final Map<Key, Integer> sold = new ConcurrentHashMap<>();
    private final Map<HoldId, QuantitySale> sales = new ConcurrentHashMap<>();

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
                : Optional.of(new Pool(section, capacity, sold(new Key(event, section)), held(event, section, now)));
    }

    @Override
    public synchronized int holdInDatabase(QuantityHold hold, Instant now) {
        int capacity = Objects.requireNonNull(capacities.get(new Key(hold.eventId(), hold.section())), "pool");
        int available =
                capacity - sold(new Key(hold.eventId(), hold.section())) - held(hold.eventId(), hold.section(), now);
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

    @Override
    public synchronized SaleOutcome sell(QuantitySale sale, Instant now) {
        if (sales.containsKey(sale.holdId())) {
            return SaleOutcome.ALREADY_SOLD;
        }
        Key key = new Key(sale.eventId(), sale.section());
        int capacity = Objects.requireNonNull(capacities.get(key), "pool");
        int heldByOthers = holds.values().stream()
                .filter(hold ->
                        hold.eventId().equals(sale.eventId()) && hold.section().equals(sale.section()))
                .filter(hold -> hold.expiresAt().isAfter(now) && !hold.id().equals(sale.holdId()))
                .mapToInt(QuantityHold::quantity)
                .sum();
        if (capacity - sold(key) - heldByOthers < sale.quantity()) {
            return SaleOutcome.LOST;
        }
        sold.merge(key, sale.quantity(), Integer::sum);
        holds.remove(sale.holdId());
        sales.put(sale.holdId(), sale);
        return SaleOutcome.SOLD;
    }

    @Override
    public Optional<QuantitySale> findSale(HoldId id) {
        return Optional.ofNullable(sales.get(id));
    }

    @Override
    public synchronized boolean releaseSale(QuantitySale sale, Instant now) {
        if (sales.remove(sale.holdId()) == null) {
            return false;
        }
        sold.merge(new Key(sale.eventId(), sale.section()), -sale.quantity(), Integer::sum);
        return true;
    }

    /** Test yardımcısı: bölümden satışsız, elle {@code count} yer satar (başkalarının satışları). */
    void sellOutside(EventId event, SectionCode section, int count) {
        sold.merge(new Key(event, section), count, Integer::sum);
    }

    private int sold(Key key) {
        return sold.getOrDefault(key, 0);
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
