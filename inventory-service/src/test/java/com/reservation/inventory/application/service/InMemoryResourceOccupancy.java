package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Bellek içi, sahte doluluk: kesişen aralığı yazmaz, {@code false} döner; süresi geçen tutmayı yok sayar. Gerçek
 * depodaki dışlama kısıtı ve aynı anda gelen iki yazma: {@code ResourceOccupancyIT}, {@code RangeHoldApiIT}.
 */
class InMemoryResourceOccupancy implements ResourceOccupancy {

    /** Bir dolu aralık: etkinliğin ({@code hold} yok) ya da doğrudan tutmanın. */
    private record Entry(
            ResourceId resource,
            TimeRange occupied,
            @Nullable RangeHold hold,
            boolean sold) {

        boolean liveAt(Instant now) {
            return hold == null || sold || hold.expiresAt().isAfter(now);
        }
    }

    private final EventRepository events;
    private final Map<Object, Entry> entries = new ConcurrentHashMap<>();
    private final Map<HoldId, RangeSale> sales = new ConcurrentHashMap<>();

    InMemoryResourceOccupancy(EventRepository events) {
        this.events = events;
    }

    @Override
    public synchronized boolean occupy(ResourceId resource, EventId event, TimeRange range, Instant now) {
        return put(event, new Entry(resource, range, null, false), now);
    }

    @Override
    public void release(EventId event) {
        entries.remove(event);
    }

    @Override
    public synchronized boolean hold(RangeHold hold, TimeRange occupied, Instant now) {
        return put(hold.id(), new Entry(hold.resourceId(), occupied, hold, false), now);
    }

    private boolean put(Object key, Entry entry, Instant now) {
        boolean overlaps = entries.values().stream()
                .anyMatch(other -> other.resource().equals(entry.resource())
                        && other.liveAt(now)
                        && other.occupied().overlaps(entry.occupied()));
        if (overlaps || entries.containsKey(key)) {
            return false;
        }
        entries.put(key, entry);
        return true;
    }

    @Override
    public Optional<RangeHold> findHold(ResourceId resource, HoldId id, Instant now) {
        Entry entry = entries.get(id);
        if (entry == null
                || entry.hold() == null
                || entry.sold()
                || !entry.liveAt(now)
                || !entry.resource().equals(resource)) {
            return Optional.empty();
        }
        return Optional.of(entry.hold());
    }

    @Override
    public void releaseHold(HoldId id) {
        entries.remove(id);
    }

    @Override
    public synchronized int purgeExpiredHolds(Instant now) {
        List<Object> expired = entries.entrySet().stream()
                .filter(entry -> !entry.getValue().liveAt(now))
                .map(Map.Entry::getKey)
                .toList();
        expired.forEach(entries::remove);
        return expired.size();
    }

    @Override
    public List<Occupation> within(ResourceId resource, TimeRange window, Instant now) {
        return entries.entrySet().stream()
                .filter(entry -> entry.getValue().resource().equals(resource)
                        && entry.getValue().liveAt(now)
                        && entry.getValue().occupied().overlaps(window))
                .map(entry -> toOccupation(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(occupation -> occupation.occupied().start()))
                .toList();
    }

    private Occupation toOccupation(Object key, Entry entry) {
        RangeHold hold = entry.hold();
        if (hold != null) {
            return entry.sold()
                    ? Occupation.sold(hold.range(), entry.occupied())
                    : Occupation.hold(hold.range(), entry.occupied());
        }
        Event event = events.findById((EventId) key).orElseThrow();
        return Occupation.event(event.id(), event.name(), event.schedule(), entry.occupied());
    }

    @Override
    public synchronized SaleOutcome sell(RangeSale sale, Instant now) {
        if (sales.containsKey(sale.holdId())) {
            return SaleOutcome.ALREADY_SOLD;
        }
        Entry entry = entries.get(sale.holdId());
        if (entry == null || entry.hold() == null || entry.sold() || !entry.liveAt(now)) {
            return SaleOutcome.LOST;
        }
        entries.put(sale.holdId(), new Entry(entry.resource(), entry.occupied(), entry.hold(), true));
        sales.put(sale.holdId(), sale);
        return SaleOutcome.SOLD;
    }

    @Override
    public Optional<RangeSale> findSale(HoldId id) {
        return Optional.ofNullable(sales.get(id));
    }

    @Override
    public synchronized int releaseHoldsOf(ResourceId resource) {
        int before = entries.size();
        entries.values().removeIf(entry -> entry.resource().equals(resource) && entry.hold() != null && !entry.sold());
        return before - entries.size();
    }

    @Override
    public synchronized boolean releaseSale(RangeSale sale, Instant now) {
        if (sales.remove(sale.holdId()) == null) {
            return false;
        }
        entries.remove(sale.holdId());
        return true;
    }
}
