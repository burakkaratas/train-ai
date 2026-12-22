package com.reservation.payment.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.math.BigDecimal;
import java.time.Instant;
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
 * payment'ın dinleyicileri (ADR-0074), booking'in ve inventory'nin payment için yazdığı olay sözleşmelerine karşı
 * ({@code booking-service/.../contracts/payment}, {@code inventory-service/.../contracts/payment/events}): ödeme isteği
 * parayı alır, satılamayan rezervasyonun parası iade edilir. Broker, kayıt servisi ve Docker yok; portlar kaydedici.
 */
@SpringBootTest(
        classes = PaymentTriggerContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {"com.reservation:booking-service", "com.reservation:inventory-service"},
        generateStubs = true)
class PaymentTriggerContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";

    @Autowired
    StubTrigger trigger;

    @Autowired
    Recording recording;

    @BeforeEach
    void clear() {
        recording.calls.clear();
    }

    /** Tutar, müşteri, sağlayıcı ve isteğin anahtarı olaydan; para bir kez alınsın diye anahtar aynen gider. */
    @Test
    void aPaymentRequestChargesTheBooking() {
        assertThat(trigger.trigger("payment_requested")).isTrue();

        assertThat(recording.calls)
                .containsExactly("request " + id("b3") + " 44444444-4444-4444-8444-444444444444 " + id("a1")
                        + " 480.00 TRY card 0193f0a0-0000-3000-8000-0000000000e3");
    }

    @Test
    void aRejectedSaleIsRefunded() {
        assertThat(trigger.trigger("sale_rejected")).isTrue();

        assertThat(recording.calls).containsExactly("refund " + id("95"));
    }

    private static UUID id(String suffix) {
        return UUID.fromString(PREFIX + suffix);
    }

    /** İki portun kaydedicisi: dinleyicinin çağrıları, sırayla. */
    static final class Recording implements PaymentRequests, PaymentCommands {

        final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public void request(
                UUID bookingId, UUID customerId, UUID providerId, Money amount, String method, String requestKey) {
            calls.add(String.join(
                    " ",
                    "request",
                    bookingId.toString(),
                    customerId.toString(),
                    providerId.toString(),
                    amount.amount().toPlainString(),
                    amount.currency().getCurrencyCode(),
                    method,
                    requestKey));
        }

        @Override
        public Payment refund(PaymentId id) {
            calls.add("refund " + id.value());
            Instant at = Instant.parse("2026-12-21T10:01:03Z");
            UUID someone = UUID.randomUUID();
            return new Payment(
                    id,
                    someone,
                    someone,
                    someone,
                    Money.of(BigDecimal.ONE, "TRY"),
                    "card",
                    PaymentStatus.REFUNDED,
                    null,
                    "sim",
                    at,
                    at);
        }

        @Override
        public Payment pay(UUID bookingId, UUID customerId, UUID providerId, Money amount, String method) {
            throw new UnsupportedOperationException("dinleyici HTTP ödemesi açmaz");
        }

        @Override
        public int settleStalePayments() {
            throw new UnsupportedOperationException("dinleyici takılı ödeme kapatmaz");
        }
    }

    /** Dinleyiciler, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({BookingEventListener.class, SaleEventListener.class})
    static class Slice {

        @Bean
        Recording recording() {
            return new Recording();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(BookingEventListener bookings, SaleEventListener sales) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    BookingEventListener.TOPIC,
                    payload -> bookings.on(ConsumerMessages.read(payload, BookingEvent.class)),
                    SaleEventListener.TOPIC,
                    payload -> sales.on(ConsumerMessages.read(payload, SaleEvent.class))));
        }
    }
}
