package com.reservation.saga.adapter.out.messaging;

import com.reservation.platform.test.AbstractOutboxIT;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;

/** Outbox'ın tutarlılığı bu servisin veritabanında ve topic'inde (ADR-0075), booking'e giden komutla. */
class OutboxIT extends AbstractOutboxIT {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @Override
    protected String topic() {
        return SagaCommandMapper.BOOKING_TOPIC;
    }

    @Override
    protected SpecificRecord event(UUID eventId, String key) {
        BookingSnapshot booking = new BookingSnapshot(
                UUID.fromString(key),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("480.00"),
                "TRY",
                "card",
                "key-" + eventId,
                new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()));
        Saga saga = new Saga(UUID.randomUUID(), booking, SagaStatus.CONFIRMED, null, null, null, 0, null, 1, NOW, NOW);
        return SagaCommandMapper.toMessage(saga, new Command.ConfirmBooking(UUID.randomUUID()), eventId, NOW)
                .record();
    }
}
