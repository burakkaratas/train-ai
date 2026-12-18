package com.reservation.inventory.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Aralık satışı: kaynağın aralığı süresi olmayan bir doluluk olur. Fiyat, tutma anında hesaplanan fiyattır
 * ({@link RangeHold#price()}): müşteri o fiyatı gördü.
 */
public record RangeSale(
        HoldId holdId,
        ResourceId resourceId,
        UUID holderId,
        TimeRange range,
        Money price,
        String soldBy,
        Instant soldAt)
        implements Sale {

    public RangeSale {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(resourceId, "resourceId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(soldBy, "soldBy");
        Objects.requireNonNull(soldAt, "soldAt");
    }

    public static RangeSale of(RangeHold hold, String soldBy, Instant now) {
        return new RangeSale(
                hold.id(),
                hold.resourceId(),
                hold.holderId(),
                hold.range(),
                hold.price(),
                soldBy,
                now.truncatedTo(ChronoUnit.MICROS));
    }
}
