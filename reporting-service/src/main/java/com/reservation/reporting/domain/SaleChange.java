package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir rezervasyonun satışı, inventory'nin olayından (ADR-0083): doluluğun payı ({@code fact_sale}). Slot ve adette bölüm
 * başına satılan birim; aralıkta kaynak ve {@code [rangeStart, rangeEnd)}.
 *
 * @param eventId etkinlik; aralıkta yok
 * @param resourceId kaynak; yalnızca aralıkta
 * @param sections bölüm başına satılan; aralıkta boş
 * @param messageId olayın kimliği; yalnızca iz için
 */
public record SaleChange(
        UUID providerId,
        UUID bookingId,
        AllocationKind allocation,
        @Nullable UUID eventId,
        @Nullable UUID resourceId,
        List<SoldSection> sections,
        @Nullable Instant rangeStart,
        @Nullable Instant rangeEnd,
        Instant soldAt,
        UUID messageId) {

    public SaleChange {
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(soldAt, "soldAt");
        Objects.requireNonNull(messageId, "messageId");
        sections = List.copyOf(sections);
    }

    /** Bölümde satılan birim: slot sayısı ya da adet. */
    public record SoldSection(String section, int units) {

        public SoldSection {
            Objects.requireNonNull(section, "section");
        }
    }
}
