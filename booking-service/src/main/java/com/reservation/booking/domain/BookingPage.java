package com.reservation.booking.domain;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Bir sayfa rezervasyon, istenen sırayla.
 *
 * @param next sonraki sayfa için {@code after}; son sayfada {@code null}
 */
public record BookingPage(List<Booking> items, @Nullable BookingId next) {

    public BookingPage {
        items = List.copyOf(items);
    }
}
