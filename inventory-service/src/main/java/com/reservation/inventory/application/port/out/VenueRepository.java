package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;
import java.util.Optional;

/** Çıkış portu: salonların saklanması. Salon değişmez: güncelleme yok. */
public interface VenueRepository {

    void add(Venue venue);

    Optional<Venue> findById(VenueId id);
}
