package com.reservation.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.notification.application.port.in.Notifications;
import com.reservation.notification.domain.Allocation;
import com.reservation.notification.domain.BookingNotice;
import com.reservation.notification.domain.NoticeType;
import com.reservation.platform.messaging.AvroEventTrust;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.avro.Conversions;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumReader;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import sh.stubborn.contract.stubrunner.StubTrigger;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.avro.AvroRecords;

/**
 * notification'ın booking olaylarını dinleyicisi, booking'in yazdığı mesaj sözleşmesine karşı (ADR-0048, ADR-0072;
 * {@code booking-service/src/contractTest/resources/contracts/notification}). Stub runner sözleşmenin gövdesini olayın
 * şemasıyla Avro kaydına çevirir; kayıt Avro'nun ikili biçimine yazılıp üretilen sınıfa okunur (deserializer'ın yaptığı
 * gibi) ve dinleyiciye verilir. Broker, kayıt servisi ve Docker yok; bildirim portu kaydedici.
 */
@SpringBootTest(
        classes = BookingEventsContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // Stub runner'ın Kafka doğrulayıcısı Confluent serializer'ıyla bir KafkaTemplate kurar; mesaj burada brokersız.
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:booking-service", generateStubs = true)
class BookingEventsContractTest {

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingNotifications notifications;

    @BeforeEach
    void clear() {
        notifications.notices.clear();
    }

    @Test
    void aCreatedBookingBecomesANoticeInTheUsersLanguage() {
        assertThat(trigger.trigger("booking_created")).isTrue();

        assertThat(notifications.notices).singleElement().satisfies(notice -> {
            assertThat(notice.type()).isEqualTo(NoticeType.CREATED);
            assertThat(notice.bookingId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000b1"));
            assertThat(notice.allocation())
                    .isEqualTo(new Allocation.Slot(UUID.fromString("0193f0a0-0000-7000-8000-0000000000c1")));
            assertThat(notice.amount()).isEqualByComparingTo("250.00");
            assertThat(notice.currency().getCurrencyCode()).isEqualTo("TRY");
            assertThat(notice.expiresAt()).isEqualTo(Instant.parse("2026-12-21T10:10:00Z"));
            assertThat(notice.email()).isEqualTo("john@reservation.test");
            assertThat(notice.locale()).isEqualTo(Locale.ENGLISH);
        });
    }

    @Test
    void anExpiredRangeBookingBecomesANoticeInTurkish() {
        assertThat(trigger.trigger("booking_expired")).isTrue();

        assertThat(notifications.notices).singleElement().satisfies(notice -> {
            assertThat(notice.type()).isEqualTo(NoticeType.EXPIRED);
            assertThat(notice.allocation())
                    .isEqualTo(new Allocation.Range(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f1")));
            assertThat(notice.amount()).isEqualByComparingTo("1200.00");
            assertThat(notice.email()).isEqualTo("ayse@reservation.test");
            assertThat(notice.locale()).isEqualTo(Locale.forLanguageTag("tr"));
        });
    }

    /** Bildirim portunun kaydedicisi: dinleyicinin ürettiği bildirimler. */
    static final class RecordingNotifications implements Notifications {

        final List<BookingNotice> notices = new CopyOnWriteArrayList<>();

        @Override
        public void notify(BookingNotice notice) {
            notices.add(notice);
        }
    }

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(BookingEventListener.class)
    static class Slice {

        @Bean
        RecordingNotifications notifications() {
            return new RecordingNotifications();
        }

        @Bean
        MessageVerifierSender<Object> bookingEventSender(BookingEventListener listener) {
            AvroEventTrust.install();
            return new MessageVerifierSender<>() {
                @Override
                public void send(Object message, String destination, @Nullable YamlContract contract) {
                    send(message, Map.of(), destination, contract);
                }

                @Override
                public <T> void send(
                        T payload,
                        @Nullable Map<String, Object> headers,
                        String destination,
                        @Nullable YamlContract contract) {
                    assertThat(destination).isEqualTo(BookingEventListener.TOPIC);
                    listener.on(toEvent(AvroRecords.toRecord(payload, BookingEvent.getClassSchema())));
                }
            };
        }

        /** Sözleşmenin kaydı Avro'nun ikili biçimine yazılır, üretilen sınıfa okunur: şemaya uymayan gövde burada düşer. */
        private static BookingEvent toEvent(GenericRecord record) {
            var data = new GenericData();
            data.addLogicalTypeConversion(new Conversions.DecimalConversion());
            try {
                var bytes = new ByteArrayOutputStream();
                var encoder = EncoderFactory.get().binaryEncoder(bytes, null);
                new GenericDatumWriter<GenericRecord>(record.getSchema(), data).write(record, encoder);
                encoder.flush();
                return new SpecificDatumReader<>(BookingEvent.class)
                        .read(null, DecoderFactory.get().binaryDecoder(bytes.toByteArray(), null));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
