package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.BookingAllocation;
import java.util.Optional;
import java.util.UUID;

/** Çıkış portu: rezervasyonların ayırmaları (ADR-0074), booking'in olaylarından. */
public interface BookingAllocations {

    /** Ayırmayı yazar; rezervasyonun ayırması zaten varsa dokunmaz. */
    void save(BookingAllocation allocation);

    Optional<BookingAllocation> find(UUID bookingId);
}
