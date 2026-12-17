package com.ticketing.event.application.service;

import com.ticketing.event.application.port.in.VenueCommands;
import com.ticketing.event.application.port.in.VenueQueries;
import com.ticketing.event.application.port.out.VenueRepository;
import com.ticketing.event.domain.Requester;
import com.ticketing.event.domain.Venue;
import com.ticketing.event.domain.VenueId;
import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.BusinessException.Reason;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Salon use case'leri (ADR-0031). */
@Service
@Transactional
class VenueService implements VenueCommands, VenueQueries {

    private final VenueRepository venues;
    private final Clock clock;

    VenueService(VenueRepository venues, Clock clock) {
        this.venues = venues;
        this.clock = clock;
    }

    @Override
    public Venue define(DefineVenueCommand command, Requester requester) {
        Venue venue = Venue.define(VenueId.newId(clock.millis()), requester, command.name(), command.sections());
        venues.add(venue);
        return venue;
    }

    @Override
    @Transactional(readOnly = true)
    public Venue get(VenueId id) {
        return find(venues, id);
    }

    /** Salon ya da 404. Etkinlik oluştururken de kullanılır. */
    static Venue find(VenueRepository venues, VenueId id) {
        return venues.findById(id)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "EVT-BUS-0006", id.value()));
    }
}
