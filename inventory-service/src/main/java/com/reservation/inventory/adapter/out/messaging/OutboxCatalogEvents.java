package com.reservation.inventory.adapter.out.messaging;

import com.reservation.events.inventory.CatalogEntry;
import com.reservation.events.inventory.CatalogEntryStatus;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.events.inventory.CatalogEventType;
import com.reservation.events.inventory.ResourceDefinition;
import com.reservation.events.inventory.SectionCapacity;
import com.reservation.inventory.application.port.out.CatalogEvents;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.Section;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Katalog olayları {@code inventory.catalog}'a (ADR-0083), outbox üzerinden (ADR-0075), değişikliğin işleminde.
 * Anahtar kaynağın ya da etkinliğin kimliği: aynı etkinliğin değişiklikleri aynı bölüme, sırayla düşer.
 */
@Component
class OutboxCatalogEvents implements CatalogEvents {

    static final String TOPIC = "inventory.catalog";

    private final Outbox outbox;

    OutboxCatalogEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void resourceDefined(Resource resource, Instant occurredAt) {
        CatalogEvent event = resourceDefinedEvent(resource, occurredAt);
        outbox.add(TOPIC, event.getResourceId(), event);
    }

    @Override
    public void resourceClosed(Resource resource, Instant occurredAt) {
        CatalogEvent event = resourceClosedEvent(resource, occurredAt);
        outbox.add(TOPIC, event.getResourceId(), event);
    }

    @Override
    public void eventChanged(Event event, EventChange change, Instant occurredAt) {
        CatalogEvent changed = eventChangedEvent(event, change, occurredAt);
        outbox.add(TOPIC, event.id().value().toString(), changed);
    }

    /** Olaya eşleme, elle (ADR-0071). */
    static CatalogEvent resourceDefinedEvent(Resource resource, Instant occurredAt) {
        var definition = new ResourceDefinition(
                resource.name(),
                resource.sections().stream().map(OutboxCatalogEvents::capacity).toList(),
                resource.rental() == null
                        ? null
                        : Math.toIntExact(resource.rental().increment().toMinutes()));
        return CatalogEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(CatalogEventType.RESOURCE_DEFINED)
                .setOccurredAt(occurredAt)
                .setProviderId(resource.ownerId().value().toString())
                .setResourceId(resource.id().value().toString())
                .setResource(definition)
                .setEvent(null)
                .build();
    }

    /** Kapatma yalnızca kaynağı söyler: tanım ve etkinlik yok (ADR-0094). */
    static CatalogEvent resourceClosedEvent(Resource resource, Instant occurredAt) {
        return CatalogEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(CatalogEventType.RESOURCE_CLOSED)
                .setOccurredAt(occurredAt)
                .setProviderId(resource.ownerId().value().toString())
                .setResourceId(resource.id().value().toString())
                .setResource(null)
                .setEvent(null)
                .build();
    }

    static CatalogEvent eventChangedEvent(Event event, EventChange change, Instant occurredAt) {
        var entry = new CatalogEntry(
                event.id().value().toString(),
                event.name(),
                event.startsAt(),
                event.endsAt(),
                CatalogEntryStatus.valueOf(event.status().name()),
                event.version());
        return CatalogEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type(change))
                .setOccurredAt(occurredAt)
                .setProviderId(event.providerId().value().toString())
                .setResourceId(event.resourceId().value().toString())
                .setResource(null)
                .setEvent(entry)
                .build();
    }

    private static CatalogEventType type(EventChange change) {
        return switch (change) {
            case PUBLISHED -> CatalogEventType.EVENT_PUBLISHED;
            case RESCHEDULED -> CatalogEventType.EVENT_RESCHEDULED;
            case CANCELLED -> CatalogEventType.EVENT_CANCELLED;
        };
    }

    private static SectionCapacity capacity(Section section) {
        return new SectionCapacity(section.code().value(), section.capacity(), !section.isStanding());
    }
}
