package com.reservation.saga.adapter.in.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.domain.Reply;
import java.util.Optional;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.events}: satış onayının (ADR-0076) ve geri almanın (ADR-0094) yanıtı. Tanınmayan tür atlanır; ret
 * nedeni olmayan ret de (şema onu zorunlu kılmaz, inventory yazar).
 */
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
            case RELEASED -> Optional.of(new Reply.Released(payment));
            case RELEASE_REJECTED -> {
                String rejection = event.getRejection();
                yield rejection == null ? Optional.empty() : Optional.of(new Reply.ReleaseRejected(payment, rejection));
            }
            case UNKNOWN -> Optional.empty();
        };
    }
}
