package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;

/** Giriş portu: salonu okumak. Salonu herkes görür (oturma planı). */
public interface VenueQueries {

    /** Yoksa {@code BusinessException(NOT_FOUND, "INV-BUS-0006")} (404). */
    Venue get(VenueId id);
}
