package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.reporting.application.port.in.ChangeIngest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

/** {@code membership.events}'in toplu dinleyicisi (ADR-0107); {@link BookingEventListener} gibi. */
@Component
class MembershipEventListener {

    static final String TOPIC = "membership.events";

    private final ChangeIngest ingest;
    private final ConsumerRecordRecoverer deadLetters;

    MembershipEventListener(ChangeIngest ingest, ConsumerRecordRecoverer deadLetters) {
        this.ingest = ingest;
        this.deadLetters = deadLetters;
    }

    @KafkaListener(topics = TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, @Nullable MembershipEvent>> records) {
        ingest.memberships(EventBatch.readCompacted(records, MembershipEventMapper::change, deadLetters));
    }
}
