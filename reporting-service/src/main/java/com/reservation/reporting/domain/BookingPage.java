package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Bir sayfa rezervasyon, eskiden yeniye.
 *
 * @param next sonraki sayfanın imleci; son sayfada {@code null}
 * @param asOf tüketicinin su seviyesi (ADR-0078, ADR-0082): okuma modeline yazılmış en yeni olayın anı, veri bu ana
 *     kadar; henüz olay yoksa {@code null}
 */
public record BookingPage(
        List<BookingRow> items,
        @Nullable BookingCursor next,
        @Nullable Instant asOf) {

    public BookingPage {
        items = List.copyOf(items);
    }
}
