package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.reporting.application.port.in.ChangeIngest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

/** {@code inventory.events}'in toplu dinleyicisi (ADR-0083); yalnızca satışlar okuma modeline yazılır. */
@Component
class SaleEventListener {

    static final String TOPIC = "inventory.events";

    private final ChangeIngest ingest;
    private final ConsumerRecordRecoverer deadLetters;

    SaleEventListener(ChangeIngest ingest, ConsumerRecordRecoverer deadLetters) {
        this.ingest = ingest;
        this.deadLetters = deadLetters;
    }

    @KafkaListener(topics = TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, @Nullable SaleEvent>> records) {
        ingest.sales(EventBatch.read(records, SaleEventMapper::change, deadLetters));
    }
}
