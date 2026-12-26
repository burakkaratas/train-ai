package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.CatalogEvents;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.Resource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Katalog olaylarını sırayla tutar: "DEFINED kaynak", "CLOSED kaynak", "PUBLISHED etkinlik sürüm". */
final class RecordingCatalogEvents implements CatalogEvents {

    final List<String> calls = new ArrayList<>();

    @Override
    public void resourceDefined(Resource resource, Instant occurredAt) {
        calls.add("DEFINED " + resource.id().value());
    }

    @Override
    public void resourceClosed(Resource resource, Instant occurredAt) {
        calls.add("CLOSED " + resource.id().value());
    }

    @Override
    public void eventChanged(Event event, EventChange change, Instant occurredAt) {
        calls.add(change + " " + event.id().value() + " " + event.version() + " " + event.status());
    }
}
