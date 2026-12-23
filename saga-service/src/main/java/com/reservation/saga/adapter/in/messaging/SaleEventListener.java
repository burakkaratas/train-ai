package com.reservation.saga.adapter.in.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.domain.Reply;
import java.util.Optional;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** {@code inventory.events}: satış onayının yanıtı (ADR-0076). Tanınmayan tür atlanır. */
@Component
class SaleEventListener {

    static final String TOPIC = "inventory.events";

    private final Sagas sagas;

    SaleEventListener(Sagas sagas) {
        this.sagas = sagas;
    }

    @KafkaListener(topics = TOPIC)
    void on(SaleEvent event) {
        reply(event).ifPresent(reply -> sagas.reply(UUID.fromString(event.getBookingId()), reply));
    }

    static Optional<Reply> reply(SaleEvent event) {
        UUID payment = UUID.fromString(event.getPaymentId());
        return switch (event.getType()) {
            case SOLD -> Optional.of(new Reply.Sold(payment));
            case REJECTED -> Optional.of(new Reply.Rejected(payment));
            case UNKNOWN -> Optional.empty();
        };
    }
}
