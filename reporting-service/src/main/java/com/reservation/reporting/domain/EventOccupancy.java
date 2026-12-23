package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Yayınlanmış bir etkinliğin doluluğu, bölüm başına (ADR-0083): satılan / kapasite. Numaralı bölümde slot, ayakta
 * bölümde adet.
 *
 * @param asOf verinin satış ve katalog için hangi ana kadar olduğu (ikisinin küçüğü)
 */
public record EventOccupancy(
        UUID eventId,
        UUID resourceId,
        Instant startsAt,
        List<Section> sections,
        @Nullable Instant asOf) {

    public EventOccupancy {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(resourceId, "resourceId");
        Objects.requireNonNull(startsAt, "startsAt");
        sections = List.copyOf(sections);
    }

    public record Section(String section, boolean numbered, long capacity, long sold) {

        public Section {
            Objects.requireNonNull(section, "section");
        }

        /** Satılan / kapasite, 0 ile 1 arası; kapasitesiz bölümde 0. */
        public double ratio() {
            return capacity == 0 ? 0 : (double) sold / capacity;
        }
    }
}
