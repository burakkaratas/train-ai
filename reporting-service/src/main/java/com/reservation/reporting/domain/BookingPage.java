package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Bir sayfa rezervasyon, eskiden yeniye.
 *
 * @param next sonraki sayfanın imleci; son sayfada {@code null}
 * @param asOf okuma modelinin en yeni olayının anı (ADR-0078): veri bu ana kadar; model boşsa {@code null}
 */
public record BookingPage(
        List<BookingRow> items,
        @Nullable BookingCursor next,
        @Nullable Instant asOf) {

    public BookingPage {
        items = List.copyOf(items);
    }
}
