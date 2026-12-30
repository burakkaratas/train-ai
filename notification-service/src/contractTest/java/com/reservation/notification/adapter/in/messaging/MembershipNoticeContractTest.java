package com.reservation.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.membership.MembershipNoticeEvent;
import com.reservation.notification.application.port.in.Notifications;
import com.reservation.notification.domain.MembershipNotice;
import com.reservation.notification.domain.Notice;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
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
 * notification'ın üyelik bildirimi dinleyicisi (ADR-0106), membership'in yazdığı sözleşmeye karşı
 * ({@code membership-service/.../contracts/notification}). Broker, kayıt servisi ve Docker yok; port kaydedici.
 */
@SpringBootTest(
        classes = MembershipNoticeContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:membership-service", generateStubs = true)
class MembershipNoticeContractTest {

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingNotifications notifications;

    @Test
    void theReminderAndTheFailedFeeBecomeNoticesInTheMembersLanguage() {
        assertThat(trigger.trigger("membership_renewal_reminder")).isTrue();
        assertThat(trigger.trigger("membership_payment_failed")).isTrue();

        assertThat(notifications.notices).hasSize(2).allSatisfy(notice -> {
            assertThat(notice.membershipId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-000000000071"));
            assertThat(notice.planName()).isEqualTo("Altın");
            assertThat(notice.amount()).isEqualByComparingTo("179.90");
            assertThat(notice.currency().getCurrencyCode()).isEqualTo("TRY");
            assertThat(notice.validUntil()).isEqualTo(Instant.parse("2027-01-29T10:01:00Z"));
            assertThat(notice.email()).isEqualTo("john@reservation.test");
            assertThat(notice.locale()).isEqualTo(Locale.ENGLISH);
        });
        assertThat(notifications.notices)
                .extracting(MembershipNotice::type)
                .containsExactly(MembershipNotice.Type.RENEWAL_REMINDER, MembershipNotice.Type.PAYMENT_FAILED);
        assertThat(notifications.notices.getLast().payBy()).isEqualTo(Instant.parse("2027-02-05T10:01:00Z"));
    }

    /** Bildirim portunun kaydedicisi. */
    static final class RecordingNotifications implements Notifications {

        final List<MembershipNotice> notices = new CopyOnWriteArrayList<>();

        @Override
        public void notify(Notice notice) {
            notices.add((MembershipNotice) notice);
        }
    }

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(MembershipNoticeListener.class)
    static class Slice {

        @Bean
        RecordingNotifications notifications() {
            return new RecordingNotifications();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(MembershipNoticeListener listener) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    MembershipNoticeListener.TOPIC,
                    payload -> listener.on(ConsumerMessages.read(payload, MembershipNoticeEvent.class))));
        }
    }
}
