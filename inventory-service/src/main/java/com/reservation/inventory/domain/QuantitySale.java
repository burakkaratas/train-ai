package com.reservation.inventory.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/** Adet satışı: havuzun satılanı {@code quantity} kadar artar. Fiyat, bölüm fiyatı × adet. */
public record QuantitySale(
        HoldId holdId,
        EventId eventId,
        SectionCode section,
        UUID holderId,
        int quantity,
        Money price,
        String soldBy,
        Instant soldAt)
        implements Sale {

    public QuantitySale {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(soldBy, "soldBy");
        Objects.requireNonNull(soldAt, "soldAt");
    }

    public static QuantitySale of(QuantityHold hold, Event event, String soldBy, Instant now) {
        return new QuantitySale(
                hold.id(),
                hold.eventId(),
                hold.section(),
                hold.holderId(),
                hold.quantity(),
                priceOf(hold, event),
                soldBy,
                now.truncatedTo(ChronoUnit.MICROS));
    }

    /** Tutmanın fiyatı: tutma anında sabitlenen tutar (ADR-0105), yoksa bölüm fiyatı × adet. Satış da teklif de (ADR-0046) bununla hesaplar. */
    public static Money priceOf(QuantityHold hold, Event event) {
        Money fixed = hold.price();
        return fixed != null ? fixed : event.priceOf(hold.section()).times(hold.quantity());
    }
}
