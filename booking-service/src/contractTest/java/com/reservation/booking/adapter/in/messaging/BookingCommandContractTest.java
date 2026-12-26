package com.reservation.booking.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.CancellationOutcomes;
import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.saga.BookingCommand;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import sh.stubborn.contract.stubrunner.StubTrigger;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;

/**
 * booking'in saga komutu dinleyicisi (ADR-0076, ADR-0094), saga'nın booking için yazdığı komut sözleşmelerine karşı
 * ({@code saga-service/.../contracts/booking}). Stub runner sözleşmenin gövdesini komutun şemasıyla Avro'ya çevirir,
 * dinleyiciye verir ({@link ConsumerMessages}).
 * Broker, kayıt servisi ve Docker yok; sonuç portu kaydedici.
 */
@SpringBootTest(
        classes = BookingCommandContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // Stub runner'ın Kafka doğrulayıcısı Confluent serializer'ıyla bir KafkaTemplate kurar; mesaj burada brokersız.
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:saga-service", generateStubs = true)
class BookingCommandContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingOutcomes outcomes;

    @BeforeEach
    void clear() {
        outcomes.calls.clear();
    }

    @Test
    void aReopenCommandReopensTheBookingWithTheReason() {
        assertThat(trigger.trigger("booking_reopen")).isTrue();

        assertThat(outcomes.calls).containsExactly("failed " + id("b4") + " INSUFFICIENT_FUNDS");
    }

    @Test
    void aFailCommandFailsTheBooking() {
        assertThat(trigger.trigger("booking_fail")).isTrue();

        assertThat(outcomes.calls).containsExactly("refunded " + id("b5") + " " + id("95"));
    }

    @Test
    void aConfirmCommandConfirmsTheBooking() {
        assertThat(trigger.trigger("booking_confirm")).isTrue();

        assertThat(outcomes.calls).containsExactly("sold " + id("b3") + " " + id("93"));
    }

    /** İptal saga'sının sonuçları (ADR-0094). */
    @Test
    void aCancelCommandCancelsAndAKeepCommandKeepsTheBooking() {
        assertThat(trigger.trigger("booking_cancel")).isTrue();
        assertThat(trigger.trigger("booking_keep")).isTrue();

        assertThat(outcomes.calls)
                .containsExactly("cancelled " + id("b8") + " " + id("98"), "kept " + id("b9") + " INV-BUS-0021");
    }

    private static UUID id(String suffix) {
        return UUID.fromString(PREFIX + suffix);
    }

    /** Sonuç portunun kaydedicisi: dinleyicinin çağrıları, sırayla. */
    static final class RecordingOutcomes implements PaymentOutcomes, CancellationOutcomes {

        final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public void paymentFailed(BookingId id, String reason) {
            calls.add("failed " + id.value() + " " + reason);
        }

        @Override
        public void sold(BookingId id, UUID paymentId) {
            calls.add("sold " + id.value() + " " + paymentId);
        }

        @Override
        public void refunded(BookingId id, UUID paymentId) {
            calls.add("refunded " + id.value() + " " + paymentId);
        }

        @Override
        public void cancelled(BookingId id, UUID paymentId) {
            calls.add("cancelled " + id.value() + " " + paymentId);
        }

        @Override
        public void kept(BookingId id, String reason) {
            calls.add("kept " + id.value() + " " + reason);
        }
    }

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(BookingCommandListener.class)
    static class Slice {

        @Bean
        RecordingOutcomes outcomes() {
            return new RecordingOutcomes();
        }

        @Bean
        MessageVerifierSender<Object> commandSender(BookingCommandListener commands) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    BookingCommandListener.TOPIC,
                    payload -> commands.on(ConsumerMessages.read(payload, BookingCommand.class))));
        }
    }
}
