package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.reporting.application.port.in.ChangeIngest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

/** {@code membership-payment.events}'in toplu dinleyicisi (ADR-0107); {@link BookingEventListener} gibi. */
@Component
class MembershipPaymentEventListener {

    static final String TOPIC = "membership-payment.events";

    private final ChangeIngest ingest;
    private final ConsumerRecordRecoverer deadLetters;

    MembershipPaymentEventListener(ChangeIngest ingest, ConsumerRecordRecoverer deadLetters) {
        this.ingest = ingest;
        this.deadLetters = deadLetters;
    }

    @KafkaListener(topics = TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, @Nullable MembershipPaymentEvent>> records) {
        ingest.membershipFees(EventBatch.read(records, MembershipPaymentEventMapper::fee, deadLetters));
    }
}
