package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Kiralanan bir kaynağın bir dönemdeki doluluğu (ADR-0083): satılan aralıkların dönemle kesişen dakikaları / dönemin
 * dakikaları. Açılış saati yok (katalogda tanımlı değil): kaynak dönemin her dakikasında açık sayılır.
 *
 * @param asOf verinin satışlar için hangi ana kadar olduğu
 */
public record ResourceOccupancy(
        UUID resourceId,
        ReportPeriod period,
        long bookedMinutes,
        long totalMinutes,
        @Nullable Instant asOf) {

    public ResourceOccupancy {
        Objects.requireNonNull(resourceId, "resourceId");
        Objects.requireNonNull(period, "period");
    }

    public double ratio() {
        return totalMinutes == 0 ? 0 : (double) bookedMinutes / totalMinutes;
    }
}
