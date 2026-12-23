package com.reservation.reporting.application.port.in;

import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingPage;
import com.reservation.reporting.domain.BookingQuery;
import com.reservation.reporting.domain.ReportScope;
import org.jspecify.annotations.Nullable;

/** Rezervasyon listesi (ADR-0078'in rapor kataloğu): kapsamdaki rezervasyonlar, açılış sırasıyla, sayfa sayfa. */
public interface BookingReports {

    /**
     * Kapsamdaki, süzgece uyan rezervasyonların bir sayfası.
     *
     * @param after önceki sayfanın {@code next}'i; ilk sayfada {@code null}
     * @param size sayfadaki en çok satır (1-{@value #MAX_SIZE})
     */
    BookingPage bookings(ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int size);

    /** Bir sayfanın en çok satırı. */
    int MAX_SIZE = 500;
}
