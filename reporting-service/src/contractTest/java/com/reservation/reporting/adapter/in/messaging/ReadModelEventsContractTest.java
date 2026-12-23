package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.reporting.application.port.in.ChangeIngest;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import sh.stubborn.contract.stubrunner.StubTrigger;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;

/**
 * reporting'in toplu dinleyicileri, booking'in ve payment'ın reporting için yazdığı mesaj sözleşmelerine karşı
 * (ADR-0048, ADR-0082; {@code booking-service/.../contracts/reporting}, {@code payment-service/.../contracts/reporting}).
 * Stub runner gövdeyi şemayla Avro'ya çevirir, kayıt üretilen sınıfa okunur ve tek kayıtlık bir parti olarak dinleyiciye
 * verilir. Broker, kayıt servisi ve ClickHouse yok; besleme portu kaydedici, DLT'ye giden olmamalı.
 */
@SpringBootTest(
        classes = ReadModelEventsContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {"com.reservation:booking-service", "com.reservation:payment-service"},
        generateStubs = true)
class ReadModelEventsContractTest {

    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingIngest ingest;

    @BeforeEach
    void clear() {
        ingest.bookings.clear();
        ingest.payments.clear();
        ingest.deadLetters.clear();
    }

    @Test
    void aCreatedBookingIsItsFirstVersion() {
        assertThat(trigger.trigger("reporting_booking_created")).isTrue();

        assertThat(ingest.bookings).singleElement().satisfies(change -> {
            assertThat(change.version()).isEqualTo(1);
            assertThat(change.state().bookingId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000b7"));
            assertThat(change.state().providerId()).isEqualTo(PROVIDER);
            assertThat(change.state().status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(change.state().allocation()).isEqualTo(AllocationKind.QUANTITY);
            assertThat(change.state().section()).isEqualTo("FLOOR");
            assertThat(change.state().amount()).isEqualByComparingTo("480.00");
            assertThat(change.state().updatedAt()).isEqualTo(Instant.parse("2026-12-21T10:00:00Z"));
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aConfirmedRangeBookingCarriesItsResourceAndVersion() {
        assertThat(trigger.trigger("reporting_booking_confirmed")).isTrue();

        assertThat(ingest.bookings).singleElement().satisfies(change -> {
            assertThat(change.version()).isEqualTo(3);
            assertThat(change.state().status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(change.state().allocation()).isEqualTo(AllocationKind.RANGE);
            assertThat(change.state().resourceId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f8"));
            assertThat(change.state().eventId()).isNull();
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aCapturedPaymentCarriesTheProviderTheAmountAndTheVersion() {
        assertThat(trigger.trigger("reporting_payment_captured")).isTrue();

        assertThat(ingest.payments).singleElement().satisfies(change -> {
            assertThat(change.outcome()).isEqualTo(PaymentOutcome.CAPTURED);
            assertThat(change.providerId()).isEqualTo(PROVIDER);
            assertThat(change.signedAmount()).isEqualByComparingTo("480.00");
            assertThat(change.currency()).isEqualTo("TRY");
            assertThat(change.version()).isEqualTo(2);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aRefundCountsNegative() {
        assertThat(trigger.trigger("reporting_payment_refunded")).isTrue();

        assertThat(ingest.payments).singleElement().satisfies(change -> {
            assertThat(change.outcome()).isEqualTo(PaymentOutcome.REFUNDED);
            assertThat(change.signedAmount()).isEqualByComparingTo("-480.00");
            assertThat(change.version()).isEqualTo(3);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    /** Besleme portunun ve DLT kurtarıcısının kaydedicisi. */
    static final class RecordingIngest implements ChangeIngest {

        final List<BookingChange> bookings = new CopyOnWriteArrayList<>();
        final List<PaymentChange> payments = new CopyOnWriteArrayList<>();
        final List<String> deadLetters = new CopyOnWriteArrayList<>();

        @Override
        public void bookings(List<BookingChange> changes) {
            bookings.addAll(changes);
        }

        @Override
        public void payments(List<PaymentChange> changes) {
            payments.addAll(changes);
        }
    }

    /** Dinleyiciler, kaydedici ve sözleşmenin mesajını tek kayıtlık parti olarak dinleyiciye ileten gönderici. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({BookingEventListener.class, PaymentEventListener.class})
    static class Slice {

        @Bean
        RecordingIngest ingest() {
            return new RecordingIngest();
        }

        @Bean
        ConsumerRecordRecoverer deadLetters(RecordingIngest ingest) {
            return (record, cause) -> ingest.deadLetters.add(record.topic() + " " + cause);
        }

        @Bean
        MessageVerifierSender<Object> readModelEventSender(
                BookingEventListener bookings, PaymentEventListener payments) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    BookingEventListener.TOPIC,
                    payload -> bookings.on(List.of(new ConsumerRecord<>(
                            BookingEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, BookingEvent.class)))),
                    PaymentEventListener.TOPIC,
                    payload -> payments.on(List.of(new ConsumerRecord<>(
                            PaymentEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, PaymentEvent.class))))));
        }
    }
}
