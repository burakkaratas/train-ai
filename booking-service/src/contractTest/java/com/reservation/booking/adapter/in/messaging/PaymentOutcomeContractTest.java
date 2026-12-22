package com.reservation.booking.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.payment.PaymentEvent;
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
 * booking'in ödeme sonucu dinleyicileri (ADR-0074), payment'ın ve inventory'nin booking için yazdığı olay sözleşmelerine
 * karşı ({@code payment-service/.../contracts/booking/events}, {@code inventory-service/.../contracts/booking/events}).
 * Stub runner sözleşmenin gövdesini olayın şemasıyla Avro'ya çevirir, dinleyiciye verir ({@link ConsumerMessages}).
 * Broker, kayıt servisi ve Docker yok; sonuç portu kaydedici.
 */
@SpringBootTest(
        classes = PaymentOutcomeContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // Stub runner'ın Kafka doğrulayıcısı Confluent serializer'ıyla bir KafkaTemplate kurar; mesaj burada brokersız.
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {"com.reservation:payment-service", "com.reservation:inventory-service"},
        generateStubs = true)
class PaymentOutcomeContractTest {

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
    void aDeclinedPaymentReopensTheBookingWithTheReason() {
        assertThat(trigger.trigger("payment_declined")).isTrue();

        assertThat(outcomes.calls).containsExactly("failed " + id("b4") + " INSUFFICIENT_FUNDS");
    }

    @Test
    void aRefundedPaymentFailsTheBooking() {
        assertThat(trigger.trigger("payment_refunded")).isTrue();

        assertThat(outcomes.calls).containsExactly("refunded " + id("b5") + " " + id("95"));
    }

    @Test
    void aSoldHoldConfirmsTheBooking() {
        assertThat(trigger.trigger("hold_sold")).isTrue();

        assertThat(outcomes.calls).containsExactly("sold " + id("b3") + " " + id("93"));
    }

    private static UUID id(String suffix) {
        return UUID.fromString(PREFIX + suffix);
    }

    /** Sonuç portunun kaydedicisi: dinleyicinin çağrıları, sırayla. */
    static final class RecordingOutcomes implements PaymentOutcomes {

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
    }

    /** Dinleyiciler, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({PaymentEventListener.class, SaleEventListener.class})
    static class Slice {

        @Bean
        RecordingOutcomes outcomes() {
            return new RecordingOutcomes();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(PaymentEventListener payments, SaleEventListener sales) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    PaymentEventListener.TOPIC,
                    payload -> payments.on(ConsumerMessages.read(payload, PaymentEvent.class)),
                    SaleEventListener.TOPIC,
                    payload -> sales.on(ConsumerMessages.read(payload, SaleEvent.class))));
        }
    }
}
