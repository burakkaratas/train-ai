package com.reservation.payment.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.membership.MembershipPaymentCommand;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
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
 * payment'ın komut dinleyicileri (ADR-0076, ADR-0104), saga'nın ve membership'in payment için yazdığı komut
 * sözleşmelerine karşı ({@code saga-service} ve {@code membership-service}, {@code contracts/payment}): CHARGE parayı alır,
 * REFUND satılamayan rezervasyonun parasını iade eder.
 * Broker, kayıt servisi ve Docker yok; portlar kaydedici.
 */
@SpringBootTest(
        classes = PaymentCommandContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {"com.reservation:saga-service", "com.reservation:membership-service"},
        generateStubs = true)
class PaymentCommandContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";

    @Autowired
    StubTrigger trigger;

    @Autowired
    Recording recording;

    @BeforeEach
    void clear() {
        recording.calls.clear();
    }

    /** Tutar, müşteri, sağlayıcı ve isteğin anahtarı komuttan; para bir kez alınsın diye anahtar aynen gider. */
    @Test
    void aChargeCommandChargesTheBooking() {
        assertThat(trigger.trigger("payment_charge")).isTrue();

        assertThat(recording.calls)
                .containsExactly("request " + id("b3") + " 44444444-4444-4444-8444-444444444444 " + id("a1")
                        + " 480.00 TRY card 0193f0a0-0000-3000-8000-0000000000e3");
    }

    /** Üyelik döneminin ücreti (ADR-0104): dönem ve anahtar komuttan; sonuç aynı anahtarla döner. */
    @Test
    void aMembershipChargeCommandChargesThePeriod() {
        assertThat(trigger.trigger("membership_charge")).isTrue();

        assertThat(recording.calls)
                .containsExactly("request " + id("71") + "/1 44444444-4444-4444-8444-444444444444 " + id("a1")
                        + " 149.90 TRY card membership:" + id("71") + ":1:1");
    }

    @Test
    void aRefundCommandRefundsThePayment() {
        assertThat(trigger.trigger("payment_refund")).isTrue();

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
                PaymentSubject subject,
                UUID customerId,
                UUID providerId,
                Money amount,
                String method,
                String requestKey) {
            calls.add(String.join(
                    " ",
                    "request",
                    switch (subject) {
                        case PaymentSubject.Booking(UUID bookingId) -> bookingId.toString();
                        case PaymentSubject.MembershipPeriod(UUID membershipId, int period) ->
                            membershipId + "/" + period;
                    },
                    customerId.toString(),
                    providerId.toString(),
                    amount.amount().setScale(2).toPlainString(),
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
                    new PaymentSubject.Booking(someone),
                    someone,
                    someone,
                    Money.of(BigDecimal.ONE, "TRY"),
                    "card",
                    null,
                    PaymentStatus.REFUNDED,
                    null,
                    "sim",
                    at,
                    at,
                    3);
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

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({PaymentCommandListener.class, MembershipPaymentCommandListener.class})
    static class Slice {

        @Bean
        Recording recording() {
            return new Recording();
        }

        @Bean
        MessageVerifierSender<Object> commandSender(
                PaymentCommandListener commands, MembershipPaymentCommandListener memberships) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    PaymentCommandListener.TOPIC,
                    payload -> commands.on(ConsumerMessages.read(payload, PaymentCommand.class)),
                    MembershipPaymentCommandListener.TOPIC,
                    payload -> memberships.on(ConsumerMessages.read(payload, MembershipPaymentCommand.class))));
        }
    }
}
