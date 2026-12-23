package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingPage;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir sayfa rezervasyon, eskiden yeniye.
 *
 * @param next sonraki sayfa için {@code cursor} değeri; son sayfada {@code null}
 * @param asOf okuma modelinin en yeni olayının anı: veri bu ana kadar; model boşsa {@code null}
 */
record BookingReportResponse(
        List<Item> items,

        @Schema(description = "Sonraki sayfa için cursor; son sayfada null") @Nullable
        String next,

        @Schema(description = "Veri bu ana kadar (okuma modelinin en yeni olayı); model boşsa null") @Nullable
        Instant asOf) {

    static BookingReportResponse from(BookingPage page) {
        BookingCursor next = page.next();
        return new BookingReportResponse(
                page.items().stream().map(Item::from).toList(), next == null ? null : next.encode(), page.asOf());
    }

    /** Bir rezervasyon. Müşteri yazılmaz: okuma modelinde yok (ADR-0078). Türe ait olmayan alan {@code null}. */
    @Schema(name = "BookingReportItem")
    record Item(
            UUID bookingId,
            UUID providerId,
            BookingStatus status,
            AllocationKind allocation,

            @Schema(description = "SLOT ve QUANTITY'de etkinlik, RANGE'de null") @Nullable
            UUID eventId,

            @Schema(description = "QUANTITY'de bölüm, ötekilerde null") @Nullable
            String section,

            @Schema(description = "RANGE'de kaynak, ötekilerde null") @Nullable
            UUID resourceId,

            Price price,
            Instant createdAt,
            Instant expiresAt,

            @Schema(description = "Son durum değişikliğinin anı")
            Instant updatedAt) {

        static Item from(BookingRow row) {
            return new Item(
                    row.bookingId(),
                    row.providerId(),
                    row.status(),
                    row.allocation(),
                    row.eventId(),
                    row.section(),
                    row.resourceId(),
                    new Price(row.amount(), row.currency()),
                    row.createdAt(),
                    row.expiresAt(),
                    row.updatedAt());
        }
    }

    /** Fiyat: tutar ve ISO 4217 para birimi. Tutar JSON'da sayı, kuruşuyla: {@code 750.00}. */
    @Schema(name = "BookingReportPrice")
    record Price(
            @Schema(example = "750.00") BigDecimal amount,
            @Schema(example = "TRY") String currency) {}
}
