package com.reservation.inventory.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.inventory.application.port.in.MembershipCopies;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.kafka.clients.consumer.ConsumerRecord;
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
 * inventory'nin üyelik dinleyicisi (ADR-0105), membership'in inventory için yazdığı sözleşmeye karşı
 * ({@code membership-service/.../contracts/inventory}): olaydaki avantajlar ve bitiş kopyaya aynen geçer. Broker, kayıt
 * servisi ve Docker yok; port kaydedici.
 */
@SpringBootTest(
        classes = MembershipEventContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:membership-service", generateStubs = true)
class MembershipEventContractTest {

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingCopies copies;

    @Test
    void anActivatedMembershipIsCopiedWithItsBenefits() {
        assertThat(trigger.trigger("membership_activated")).isTrue();

        assertThat(copies.applied)
                .containsExactly(new Membership(
                        id("71"),
                        UUID.fromString("44444444-4444-4444-8444-444444444444"),
                        new ProviderId(id("a1")),
                        1,
                        new MemberBenefits(10, Duration.ofDays(1), 30),
                        Instant.parse("2027-01-29T10:01:00Z")));
    }

    private static UUID id(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }

    /** Kopya portunun kaydedicisi. */
    static final class RecordingCopies implements MembershipCopies {

        final List<Membership> applied = new CopyOnWriteArrayList<>();

        @Override
        public void apply(Membership membership) {
            applied.add(membership);
        }

        @Override
        public void remove(UUID membership) {
            throw new AssertionError("Sözleşmede silme mesajı yok");
        }
    }

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(MembershipEventListener.class)
    static class Slice {

        @Bean
        RecordingCopies copies() {
            return new RecordingCopies();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(MembershipEventListener memberships) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    MembershipEventListener.TOPIC,
                    payload -> memberships.on(new ConsumerRecord<>(
                            MembershipEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, MembershipEvent.class)))));
        }
    }
}
