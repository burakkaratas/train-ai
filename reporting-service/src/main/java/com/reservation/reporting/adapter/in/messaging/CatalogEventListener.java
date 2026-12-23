package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.inventory.CatalogEvent;
import com.reservation.reporting.application.port.in.ChangeIngest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

/** {@code inventory.catalog}'un toplu dinleyicisi (ADR-0083): kaynaklar ve etkinlikler, doluluğun paydası. */
@Component
class CatalogEventListener {

    static final String TOPIC = "inventory.catalog";

    private final ChangeIngest ingest;
    private final ConsumerRecordRecoverer deadLetters;

    CatalogEventListener(ChangeIngest ingest, ConsumerRecordRecoverer deadLetters) {
        this.ingest = ingest;
        this.deadLetters = deadLetters;
    }

    @KafkaListener(topics = TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, @Nullable CatalogEvent>> records) {
        ingest.catalog(EventBatch.read(records, CatalogEventMapper::change, deadLetters));
    }
}
