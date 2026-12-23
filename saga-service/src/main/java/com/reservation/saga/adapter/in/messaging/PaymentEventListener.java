package com.reservation.saga.adapter.in.messaging;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.domain.Reply;
import java.util.Optional;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** {@code payment.events}: payment'ın yanıtları (ADR-0076). Tanınmayan tür (şemanın evrimi) atlanır. */
@Component
class PaymentEventListener {

    static final String TOPIC = "payment.events";

    /** Ret nedeni yoksa booking'e giden neden (ADR-0074 ile aynı). */
    static final String DECLINED = "declined";

    private final Sagas sagas;

    PaymentEventListener(Sagas sagas) {
        this.sagas = sagas;
    }

    @KafkaListener(topics = TOPIC)
    void on(PaymentEvent event) {
        reply(event).ifPresent(reply -> sagas.reply(UUID.fromString(event.getBookingId()), reply));
    }

    static Optional<Reply> reply(PaymentEvent event) {
        UUID payment = UUID.fromString(event.getPaymentId());
        return switch (event.getType()) {
            case CAPTURED -> Optional.of(new Reply.Captured(payment));
            case DECLINED -> {
                String reason = event.getDeclineReason();
                yield Optional.of(new Reply.Declined(reason == null ? DECLINED : reason));
            }
            case FAILED -> Optional.of(new Reply.PaymentFailed());
            case REFUNDED -> Optional.of(new Reply.Refunded(payment));
            case UNKNOWN -> Optional.empty();
        };
    }
}
