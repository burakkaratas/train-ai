package com.reservation.booking.adapter.out.messaging;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.test.AbstractOutboxIT;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;

/** Outbox'ın tutarlılığı bu servisin veritabanında ve topic'inde (ADR-0075), rezervasyon olayıyla. */
class OutboxIT extends AbstractOutboxIT {

    private static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @Override
    protected String topic() {
        return OutboxBookingEvents.TOPIC;
    }

    @Override
    protected SpecificRecord event(UUID eventId, String key) {
        var hold = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
        var quote = new HoldQuote(
                hold.holdId(),
                CUSTOMER,
                UUID.randomUUID(),
                Money.of(new BigDecimal("250"), "TRY"),
                NOW.plusSeconds(600));
        Booking booking = Booking.open(
                new BookingId(UUID.fromString(key)),
                CUSTOMER,
                new Contact("ayse@reservation.test", "tr"),
                hold,
                quote,
                NOW);
        return BookingEventMapper.toEvent(booking, eventId, NOW);
    }
}
