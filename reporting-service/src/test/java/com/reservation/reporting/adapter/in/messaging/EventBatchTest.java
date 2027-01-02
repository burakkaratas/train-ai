package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.BookingChange;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.support.serializer.SerializationUtils;

/**
 * Toplu dinleyicinin partisi (ADR-0082): okunamayan ve yazılamayan kayıt DLT'ye, tanınmayan tür atlanır, gerisi
 * sırasıyla değişiklik olur.
 */
class EventBatchTest {

    static final SlotAllocation SLOT =
            new SlotAllocation(UUID.randomUUID().toString(), UUID.randomUUID().toString());

    final List<String> deadLetters = new ArrayList<>();
    final ConsumerRecordRecoverer recoverer = (record, cause) ->
            deadLetters.add(record.offset() + " " + cause.getClass().getSimpleName());

    @Test
    void aBadRecordGoesToTheDeadLettersAndTheRestIsRead() {
        List<ConsumerRecord<String, @Nullable BookingEvent>> records = List.of(
                record(0, BookingEventMapperTest.event(BookingEventType.CREATED, SLOT, 1)),
                unreadable(1),
                record(2, BookingEventMapperTest.event(BookingEventType.UNKNOWN, SLOT, 2)),
                record(3, withBookingId("not-a-uuid")),
                record(4, null),
                record(5, BookingEventMapperTest.event(BookingEventType.CONFIRMED, SLOT, 3)));

        List<BookingChange> changes = EventBatch.read(records, BookingEventMapper::change, recoverer);

        assertThat(changes).extracting(BookingChange::version).containsExactly(1L, 3L);
        assertThat(deadLetters)
                .containsExactly("1 DeserializationException", "3 IllegalArgumentException", "4 SystemException");
    }

    @Test
    void anEventThatCannotBeWrittenGoesToTheDeadLetters() {
        List<ConsumerRecord<String, @Nullable BookingEvent>> records =
                List.of(record(7, BookingEventMapperTest.event(BookingEventType.CREATED, SLOT, 1)));

        List<BookingChange> changes = EventBatch.read(
                records,
                event -> {
                    throw EventBatch.missing("providerId");
                },
                recoverer);

        assertThat(changes).isEmpty();
        assertThat(deadLetters).containsExactly("7 SystemException");
        assertThat(EventBatch.missing("amount").code()).isEqualTo("RPT-SYS-0001");
        assertThat(EventBatch.missing("amount").args()).containsExactly("amount", "null");
    }

    /** Silme mesajı atlanır; okunamayan kaydın değeri de boştur ama yine DLT'ye gider. */
    @Test
    void aTombstoneOfACompactedTopicIsSkipped() {
        List<ConsumerRecord<String, @Nullable BookingEvent>> records = List.of(
                record(0, null),
                unreadable(1),
                record(2, BookingEventMapperTest.event(BookingEventType.CREATED, SLOT, 1)));

        List<BookingChange> changes = EventBatch.readCompacted(records, BookingEventMapper::change, recoverer);

        assertThat(changes).extracting(BookingChange::version).containsExactly(1L);
        assertThat(deadLetters).containsExactly("1 DeserializationException");
    }

    private static BookingEvent withBookingId(String id) {
        return BookingEventMapperTest.event(BookingEventType.CREATED, SLOT, 1, id);
    }

    private static ConsumerRecord<String, @Nullable BookingEvent> record(long offset, @Nullable BookingEvent event) {
        return new ConsumerRecord<>(BookingEventListener.TOPIC, 0, offset, "key", event);
    }

    /** {@code ErrorHandlingDeserializer}'ın yaptığı gibi: değer yok, hata başlıkta (kendi başlık türüyle). */
    private static ConsumerRecord<String, @Nullable BookingEvent> unreadable(long offset) {
        ConsumerRecord<String, @Nullable BookingEvent> record = record(offset, null);
        SerializationUtils.deserializationException(
                record.headers(), new byte[] {1, 2, 3}, new SystemException("RPT-SYS-0001", null), false);
        return record;
    }
}
