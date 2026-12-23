package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.reporting.application.port.in.ChangeIngest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

/** {@code payment.events}'in toplu dinleyicisi (ADR-0082); {@link BookingEventListener} gibi. */
@Component
class PaymentEventListener {

    static final String TOPIC = "payment.events";

    private final ChangeIngest ingest;
    private final ConsumerRecordRecoverer deadLetters;

    PaymentEventListener(ChangeIngest ingest, ConsumerRecordRecoverer deadLetters) {
        this.ingest = ingest;
        this.deadLetters = deadLetters;
    }

    @KafkaListener(topics = TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, @Nullable PaymentEvent>> records) {
        ingest.payments(EventBatch.read(records, PaymentEventMapper::change, deadLetters));
    }
}
