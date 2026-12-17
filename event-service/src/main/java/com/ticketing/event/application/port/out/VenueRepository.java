package com.ticketing.event.application.port.out;

import com.ticketing.event.domain.Venue;
import com.ticketing.event.domain.VenueId;
import java.util.Optional;

/** Çıkış portu: salonların saklanması. Salon değişmez: güncelleme yok. */
public interface VenueRepository {

    void add(Venue venue);

    Optional<Venue> findById(VenueId id);
}
