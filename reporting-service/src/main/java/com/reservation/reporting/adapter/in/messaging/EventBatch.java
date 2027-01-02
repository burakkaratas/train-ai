package com.reservation.reporting.adapter.in.messaging;

import com.reservation.platform.error.ReservationException;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.log.LogAccessor;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.support.KafkaUtils;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.SerializationUtils;

/**
 * Toplu dinleyicinin partisi (ADR-0082): kayıtlar alan değişikliğine çevrilir. Bozuk kayıt partiyi durdurmaz:
 *
 * <ul>
 *   <li>okunamayan (şemaya uymayan, bozuk; {@code ErrorHandlingDeserializer} hatayı başlığa koydu) ya da okuma modeline
 *       yazılamayan (alan eksik, {@code RPT-SYS-0001}) kayıt hemen DLT'ye yazılır, platformun kurtarıcısıyla
 *       (okunamayan ham baytlarıyla);
 *   <li>okuma modeline yazılmayan tür (satılamayan satış, {@code REJECTED}) ve tanınmayan tür ({@code UNKNOWN}: üretici
 *       yeni bir tür ekledi, bu sürüm bilmiyor) atlanır: hata değil, şema evriminin beklenen hali;
 *   <li>sıkıştırılmış topic'te boş değer silme mesajıdır (tombstone, ADR-0109) ve atlanır ({@link #readCompacted}).
 *       Öbür topic'lerde boş değer beklenmez, DLT'ye gider.
 * </ul>
 *
 * <p>Kayıt başına yeniden deneme yok: çeviri saf bir fonksiyon, ikinci denemede de aynı sonucu verir. Yazma hatası
 * (ClickHouse) bütün partiyi yeniden denetir ({@link MessagingConfiguration}).
 */
final class EventBatch {

    private static final Logger LOG = LoggerFactory.getLogger(EventBatch.class);
    private static final LogAccessor DESERIALIZATION_LOG = new LogAccessor(EventBatch.class);

    private EventBatch() {}

    /**
     * @param change olaydan değişikliğe; tanınmayan türde {@code null}, yazılamayan olayda {@link SystemException}
     * @param deadLetters DLT'ye yazan kurtarıcı; yazamazsa hata partiyi yeniden denetir
     */
    static <E, C> List<C> read(
            List<ConsumerRecord<String, @Nullable E>> records,
            Function<E, @Nullable C> change,
            ConsumerRecordRecoverer deadLetters) {
        return read(records, change, deadLetters, false);
    }

    /**
     * Sıkıştırılmış topic'in partisi. Silinen kaydın okuma modelindeki satırı kalır: müşteri kimliği taşımıyor, geçmiş
     * raporlar değişmemeli.
     */
    static <E, C> List<C> readCompacted(
            List<ConsumerRecord<String, @Nullable E>> records,
            Function<E, @Nullable C> change,
            ConsumerRecordRecoverer deadLetters) {
        return read(records, change, deadLetters, true);
    }

    private static <E, C> List<C> read(
            List<ConsumerRecord<String, @Nullable E>> records,
            Function<E, @Nullable C> change,
            ConsumerRecordRecoverer deadLetters,
            boolean tombstones) {
        List<C> changes = new ArrayList<>(records.size());
        for (ConsumerRecord<String, @Nullable E> record : records) {
            DeserializationException unreadable = SerializationUtils.getExceptionFromHeader(
                    record, KafkaUtils.VALUE_DESERIALIZER_EXCEPTION_HEADER, DESERIALIZATION_LOG);
            E event = record.value();
            if (tombstones && unreadable == null && event == null) {
                continue;
            }
            if (unreadable != null || event == null) {
                deadLetter(record, unreadable != null ? unreadable : missing("value"), deadLetters);
                continue;
            }
            try {
                C read = change.apply(event);
                if (read == null) {
                    LogEvents.event(LOG.atInfo(), "reporting.ingest.skip", EventOutcome.SUCCESS)
                            .addKeyValue("messaging.destination.name", record.topic())
                            .log("Event type not written to the read model, skipped");
                } else {
                    changes.add(read);
                }
            } catch (ReservationException | IllegalArgumentException invalid) {
                deadLetter(record, invalid, deadLetters);
            }
        }
        return changes;
    }

    /** Olayın zorunlu bir alanı yok ({@code RPT-SYS-0001}). */
    static SystemException missing(String field) {
        return unreadable(field, "null");
    }

    /** Olayın bir alanı bu sürümün tanımadığı değerde ({@code RPT-SYS-0001}): yükseltmeden sonra DLT'den yeniden okunur. */
    static SystemException unreadable(String field, Object value) {
        return new SystemException("RPT-SYS-0001", null, field, value);
    }

    private static void deadLetter(ConsumerRecord<String, ?> record, Exception cause, ConsumerRecordRecoverer letters) {
        LogEvents.event(LOG.atWarn(), "reporting.ingest.dead-letter", EventOutcome.FAILURE)
                .addKeyValue("messaging.destination.name", record.topic())
                .addKeyValue("messaging.kafka.offset", record.offset())
                .addKeyValue("error.type", cause.getClass().getName())
                .log("Event cannot be written to the read model, sent to the dead letter topic");
        letters.accept(record, cause);
    }
}
