package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.inventory.CatalogEntry;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.events.inventory.ResourceDefinition;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.CatalogStatus;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * inventory'nin katalog olayından değişikliğe (ADR-0083), elle (ADR-0071). Etkinliğin durumu olayın türünden değil
 * olaydaki kayıttan okunur: tür neden yayınlandığını, kayıt sonrasını söyler (sürümle birlikte).
 */
final class CatalogEventMapper {

    private CatalogEventMapper() {}

    /** Tanınmayan türde ({@code UNKNOWN}) {@code null}. */
    static @Nullable CatalogChange change(CatalogEvent event) {
        return switch (event.getType()) {
            case RESOURCE_DEFINED -> resource(event);
            case EVENT_PUBLISHED, EVENT_RESCHEDULED, EVENT_CANCELLED -> entry(event);
            // Kaynağın kapatılması (ADR-0094) okuma modelini değiştirmez: kapasite aynı, boyutta kaynağın durumu yok.
            case RESOURCE_CLOSED, UNKNOWN -> null;
        };
    }

    private static CatalogChange resource(CatalogEvent event) {
        ResourceDefinition resource = event.getResource();
        if (resource == null) {
            throw EventBatch.missing("resource");
        }
        return new CatalogChange.ResourceDefined(
                UUID.fromString(event.getProviderId()),
                UUID.fromString(event.getResourceId()),
                resource.getSections().stream()
                        .map(section -> new CatalogChange.SectionCapacity(
                                section.getSection(), section.getCapacity(), section.getNumbered()))
                        .toList(),
                event.getOccurredAt(),
                UUID.fromString(event.getEventId()));
    }

    private static CatalogChange entry(CatalogEvent event) {
        CatalogEntry entry = event.getEvent();
        if (entry == null) {
            throw EventBatch.missing("event");
        }
        return new CatalogChange.EventChanged(
                UUID.fromString(event.getProviderId()),
                UUID.fromString(entry.getEventId()),
                UUID.fromString(event.getResourceId()),
                entry.getName(),
                entry.getStartsAt(),
                entry.getEndsAt(),
                status(entry),
                entry.getVersion(),
                event.getOccurredAt(),
                UUID.fromString(event.getEventId()));
    }

    /** Tanınmayan durum yazılmaz, DLT'ye gider: atlansa etkinliğin son sürümü kaybolurdu. */
    private static CatalogStatus status(CatalogEntry entry) {
        return switch (entry.getStatus()) {
            case DRAFT -> CatalogStatus.DRAFT;
            case PUBLISHED -> CatalogStatus.PUBLISHED;
            case CANCELLED -> CatalogStatus.CANCELLED;
            case UNKNOWN -> throw EventBatch.unreadable("event.status", entry.getStatus());
        };
    }
}
