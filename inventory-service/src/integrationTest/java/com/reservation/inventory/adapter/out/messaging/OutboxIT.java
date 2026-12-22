package com.reservation.inventory.adapter.out.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.platform.test.AbstractOutboxIT;
import java.time.Instant;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;

/** Outbox'ın tutarlılığı bu servisin veritabanında ve topic'inde (ADR-0075), satış olayıyla. */
class OutboxIT extends AbstractOutboxIT {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @Override
    protected String topic() {
        return OutboxSaleEvents.TOPIC;
    }

    @Override
    protected SpecificRecord event(UUID eventId, String key) {
        var allocation = new BookingAllocation(
                UUID.fromString(key),
                UUID.randomUUID(),
                new HoldId(UUID.randomUUID()),
                new Target.Slot(new EventId(UUID.randomUUID())));
        SaleEvent sold = OutboxSaleEvents.event(SaleEventType.SOLD, allocation, UUID.randomUUID(), null, NOW);
        return SaleEvent.newBuilder(sold).setEventId(eventId.toString()).build();
    }
}
