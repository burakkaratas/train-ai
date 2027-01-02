package com.reservation.membership.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.membership.domain.MembershipId;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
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
 * membership'in dinleyicisi (ADR-0104), payment'ın membership için yazdığı olay sözleşmelerine karşı
 * ({@code payment-service/.../contracts/membership/events}). Broker, kayıt servisi ve Docker yok; giriş portu kaydedici.
 */
@SpringBootTest(
        classes = MembershipPaymentContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:payment-service", generateStubs = true)
class MembershipPaymentContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";

    @Autowired
    StubTrigger trigger;

    @Autowired
    Recording recording;

    @Test
    void thePaymentsOutcomesMoveTheMembership() {
        assertThat(trigger.trigger("membership_payment_captured")).isTrue();
        assertThat(trigger.trigger("membership_payment_declined")).isTrue();
        assertThat(trigger.trigger("membership_payment_failed")).isTrue();

        assertThat(recording.calls)
                .containsExactly(
                        "captured " + PREFIX + "71 1",
                        "failed " + PREFIX + "72 membership:" + PREFIX + "72:1:1 INSUFFICIENT_FUNDS",
                        "failed " + PREFIX + "73 membership:" + PREFIX + "73:1:1 provider-unreachable");
    }

    static final class Recording implements MembershipProgress {

        final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public void captured(MembershipId id, int period) {
            calls.add("captured " + id + " " + period);
        }

        @Override
        public void paymentFailed(MembershipId id, String paymentKey, String reason) {
            calls.add("failed " + id + " " + paymentKey + " " + reason);
        }

        @Override
        public int processDue() {
            throw new UnsupportedOperationException("dinleyici zamanlanmış iş çalıştırmaz");
        }

        @Override
        public boolean closeAll(UUID customerId) {
            throw new UnsupportedOperationException();
        }
    }

    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(MembershipPaymentEventListener.class)
    static class Slice {

        @Bean
        Recording recording() {
            return new Recording();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(MembershipPaymentEventListener payments) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    MembershipPaymentEventListener.TOPIC,
                    payload -> payments.on(ConsumerMessages.read(payload, MembershipPaymentEvent.class))));
        }
    }
}
