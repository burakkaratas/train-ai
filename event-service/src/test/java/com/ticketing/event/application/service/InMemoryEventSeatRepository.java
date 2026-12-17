package com.ticketing.event.application.service;

import com.ticketing.event.application.port.out.EventSeatRepository;
import com.ticketing.event.application.port.out.VenueRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventSeat;
import com.ticketing.event.domain.SeatId;
import com.ticketing.event.domain.SeatRow;
import com.ticketing.event.domain.SeatStatus;
import com.ticketing.event.domain.Section;
import com.ticketing.event.domain.SectionCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bellek içi, sahte koltuk deposu: gerçek depo gibi koltukları salonun sıralarından kurar. Gerçek depodaki tek
 * {@code INSERT ... SELECT}: {@code JpaEventSeatRepositoryIT}.
 */
class InMemoryEventSeatRepository implements EventSeatRepository {

    private final VenueRepository venues;
    private final Map<EventId, List<EventSeat>> seats = new ConcurrentHashMap<>();

    InMemoryEventSeatRepository(VenueRepository venues) {
        this.venues = venues;
    }

    @Override
    public int createFor(Event event) {
        List<EventSeat> created = new ArrayList<>();
        for (Section section : venues.findById(event.venueId()).orElseThrow().sections()) {
            for (SeatRow row : section.rows()) {
                for (int number = 1; number <= row.seats(); number++) {
                    created.add(new EventSeat(
                            new SeatId(UUID.randomUUID()), section.code(), row.label(), number, SeatStatus.AVAILABLE));
                }
            }
        }
        if (seats.putIfAbsent(event.id(), List.copyOf(created)) != null) {
            throw new IllegalStateException("koltuklar zaten var: " + event.id());
        }
        return created.size();
    }

    @Override
    public List<EventSeat> findBySection(EventId event, SectionCode section) {
        return seats.getOrDefault(event, List.of()).stream()
                .filter(seat -> seat.section().equals(section))
                .toList();
    }
}
