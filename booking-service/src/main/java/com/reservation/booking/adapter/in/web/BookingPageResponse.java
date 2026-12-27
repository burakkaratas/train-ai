package com.reservation.booking.adapter.in.web;

import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingPage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir sayfa rezervasyon, istenen sırayla.
 *
 * @param next sonraki sayfa için {@code after} değeri; son sayfada {@code null}
 */
record BookingPageResponse(
        List<BookingResponse> items, @Nullable UUID next) {

    static BookingPageResponse from(BookingPage page, Instant now) {
        BookingId next = page.next();
        return new BookingPageResponse(
                page.items().stream()
                        .map(booking -> BookingResponse.from(booking, now))
                        .toList(),
                next == null ? null : next.value());
    }
}
