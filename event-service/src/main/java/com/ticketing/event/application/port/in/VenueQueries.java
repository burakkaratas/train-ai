package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Venue;
import com.ticketing.event.domain.VenueId;

/** Giriş portu: salonu okumak. Salonu herkes görür (oturma planı). */
public interface VenueQueries {

    /** Yoksa {@code BusinessException(NOT_FOUND, "EVT-BUS-0006")} (404). */
    Venue get(VenueId id);
}
