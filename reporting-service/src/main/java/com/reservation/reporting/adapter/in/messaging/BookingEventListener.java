package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.reporting.application.port.in.ChangeIngest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

/**
 * {@code booking.events}'in toplu dinleyicisi (ADR-0082): bir {@code poll}'un kayıtları tek seferde okuma modeline.
 * Offset yazma başarılı olunca ilerler; yazma düşerse parti yeniden gelir.
 */
@Component
class BookingEventListener {

    static final String TOPIC = "booking.events";

    private final ChangeIngest ingest;
    private final ConsumerRecordRecoverer deadLetters;

    BookingEventListener(ChangeIngest ingest, ConsumerRecordRecoverer deadLetters) {
        this.ingest = ingest;
        this.deadLetters = deadLetters;
    }

    @KafkaListener(topics = TOPIC, batch = "true")
    void on(List<ConsumerRecord<String, @Nullable BookingEvent>> records) {
        ingest.bookings(EventBatch.read(records, BookingEventMapper::change, deadLetters));
    }
}
