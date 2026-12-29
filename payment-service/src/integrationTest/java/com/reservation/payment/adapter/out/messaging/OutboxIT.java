package com.reservation.payment.adapter.out.messaging;

import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.test.AbstractOutboxIT;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.apache.avro.specific.SpecificRecord;

/** Outbox'ın tutarlılığı bu servisin veritabanında ve topic'inde (ADR-0075), ödeme olayıyla. */
class OutboxIT extends AbstractOutboxIT {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @Override
    protected String topic() {
        return OutboxPaymentEvents.TOPIC;
    }

    @Override
    protected SpecificRecord event(UUID eventId, String key) {
        PaymentSubject.Booking booking = new PaymentSubject.Booking(UUID.fromString(key));
        Payment pending = Payment.pending(
                PaymentId.newId(NOW.toEpochMilli()),
                booking,
                UUID.randomUUID(),
                UUID.randomUUID(),
                Money.of(new BigDecimal("480.00"), "TRY"),
                "card",
                null,
                NOW);
        return PaymentEventMapper.toEvent(
                pending.captured("ref-" + eventId, NOW.plusSeconds(1)), booking, eventId, NOW);
    }
}
