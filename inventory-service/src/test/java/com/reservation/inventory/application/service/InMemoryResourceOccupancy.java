package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bellek içi, sahte doluluk: kesişen aralığı yazmaz, {@code false} döner. Gerçek depodaki dışlama kısıtı ve aynı anda
 * gelen iki yayınlama: {@code JdbcResourceOccupancyIT}.
 */
class InMemoryResourceOccupancy implements ResourceOccupancy {

    private record Entry(ResourceId resource, TimeRange range) {}

    private final EventRepository events;
    private final Map<EventId, Entry> entries = new ConcurrentHashMap<>();

    InMemoryResourceOccupancy(EventRepository events) {
        this.events = events;
    }

    @Override
    public synchronized boolean occupy(ResourceId resource, EventId event, TimeRange range) {
        boolean overlaps = entries.values().stream()
                .anyMatch(entry ->
                        entry.resource().equals(resource) && entry.range().overlaps(range));
        if (overlaps || entries.containsKey(event)) {
            return false;
        }
        entries.put(event, new Entry(resource, range));
        return true;
    }

    @Override
    public void release(EventId event) {
        entries.remove(event);
    }

    @Override
    public List<Occupation> within(ResourceId resource, TimeRange window) {
        return entries.entrySet().stream()
                .filter(entry -> entry.getValue().resource().equals(resource)
                        && entry.getValue().range().overlaps(window))
                .map(entry -> {
                    Event event = events.findById(entry.getKey()).orElseThrow();
                    return new Occupation(
                            event.id(),
                            event.name(),
                            event.schedule(),
                            entry.getValue().range());
                })
                .sorted(Comparator.comparing(occupation -> occupation.occupied().start()))
                .toList();
    }
}
