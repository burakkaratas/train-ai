package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * booking'deki bir rezervasyonun ayırması (ADR-0074): hangi tutma, kimin adına. booking'in olaylarından öğrenilir
 * ({@code booking.events}); para alınınca ({@code payment.events}) satış bununla yapılır.
 *
 * @param holderId tutan müşteri (JWT {@code sub}); satış onun adına
 */
public record BookingAllocation(UUID bookingId, UUID holderId, HoldId holdId, Target target) {

    public BookingAllocation {
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(target, "target");
    }

    /** Tutmanın yeri: ayırma türüne göre (ADR-0039). */
    public sealed interface Target {

        /** Etkinlikte adlı slotlar. */
        record Slot(EventId event) implements Target {}

        /** Etkinliğin bir bölümünde adet. */
        record Quantity(EventId event, SectionCode section) implements Target {}

        /** Bir kaynağın zaman aralığı. */
        record Range(ResourceId resource) implements Target {}
    }
}
