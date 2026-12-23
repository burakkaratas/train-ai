package com.reservation.saga.adapter.out.messaging;

import com.reservation.platform.outbox.Outbox;
import com.reservation.saga.application.port.out.SagaCommands;
import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Saga;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Saga'nın komutları outbox üzerinden (ADR-0075, ADR-0076): saga'yı yazan işlemin içinde {@code outbox_event}'e,
 * commit'ten sonra Kafka'ya. Anahtar rezervasyonun kimliği: bir rezervasyonun komutları her topic'te sırayla.
 */
@Component
class OutboxSagaCommands implements SagaCommands {

    private final Outbox outbox;

    OutboxSagaCommands(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void send(Saga saga, Command command, Instant issuedAt) {
        SagaCommandMapper.Message message = SagaCommandMapper.toMessage(saga, command, UUID.randomUUID(), issuedAt);
        outbox.add(message.topic(), saga.booking().bookingId().toString(), message.record());
    }
}
