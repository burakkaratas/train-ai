package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingQuery;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.ReportScope;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Rezervasyonların okuma modelindeki son durumu ({@code booking_current}). */
public interface BookingReadModel {

    /**
     * Kapsamdaki, süzgece uyan satırlar, {@code (createdAt, bookingId)} sırasıyla, {@code after}'dan sonra, en çok
     * {@code limit} tane. {@code asOf} kapsamdan bağımsız: tablonun en yeni olayı (ADR-0081).
     */
    Slice bookings(ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int limit);

    /**
     * Okunan satırlar ve verinin hangi ana kadar olduğu.
     *
     * @param asOf tablonun en yeni olayının anı; tablo boşsa {@code null}
     */
    record Slice(List<BookingRow> rows, @Nullable Instant asOf) {

        public Slice {
            rows = List.copyOf(rows);
        }
    }
}
