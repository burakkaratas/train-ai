package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Kataloğun bir değişikliği, inventory'nin olayından (ADR-0083): doluluğun boyut tabloları ({@code dim_resource_section},
 * {@code dim_event}).
 */
public sealed interface CatalogChange {

    UUID providerId();

    Instant occurredAt();

    /** Kaynak tanımlandı: bölümleri ve kapasiteleri; kaynak sonra değişmez. */
    record ResourceDefined(
            UUID providerId, UUID resourceId, List<SectionCapacity> sections, Instant occurredAt, UUID messageId)
            implements CatalogChange {

        public ResourceDefined {
            Objects.requireNonNull(providerId, "providerId");
            Objects.requireNonNull(resourceId, "resourceId");
            Objects.requireNonNull(occurredAt, "occurredAt");
            Objects.requireNonNull(messageId, "messageId");
            sections = List.copyOf(sections);
        }
    }

    /**
     * Etkinliğin değişiklikten sonraki hali.
     *
     * @param version etkinliğin sürümü: okuma modeli en yüksek sürümü tutar
     */
    record EventChanged(
            UUID providerId,
            UUID eventId,
            UUID resourceId,
            String name,
            Instant startsAt,
            Instant endsAt,
            CatalogStatus status,
            long version,
            Instant occurredAt,
            UUID messageId)
            implements CatalogChange {

        public EventChanged {
            Objects.requireNonNull(providerId, "providerId");
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(resourceId, "resourceId");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(startsAt, "startsAt");
            Objects.requireNonNull(endsAt, "endsAt");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(occurredAt, "occurredAt");
            Objects.requireNonNull(messageId, "messageId");
        }
    }

    /**
     * Bölümün kapasitesi.
     *
     * @param numbered numaralı bölüm (slot) mı, ayakta (adet) mı
     */
    record SectionCapacity(String section, int capacity, boolean numbered) {

        public SectionCapacity {
            Objects.requireNonNull(section, "section");
        }
    }
}
