package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.VenueRepository;
import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Bellek içi, sahte salon deposu ({@link EventServiceTest}, {@link VenueServiceTest}). */
class InMemoryVenueRepository implements VenueRepository {

    private final Map<VenueId, Venue> venues = new ConcurrentHashMap<>();

    @Override
    public void add(Venue venue) {
        if (venues.putIfAbsent(venue.id(), venue) != null) {
            throw new IllegalStateException("salon zaten var: " + venue.id());
        }
    }

    @Override
    public Optional<Venue> findById(VenueId id) {
        return Optional.ofNullable(venues.get(id));
    }
}
