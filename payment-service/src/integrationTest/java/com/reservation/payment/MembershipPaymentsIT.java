package com.reservation.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.membership.MembershipPaymentCommand;
import com.reservation.events.membership.MembershipPaymentCommandType;
import com.reservation.events.membership.Money;
import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Üyelik ücreti (ADR-0104), uçtan uca: membership'in komutu parayı alır, sonuç {@code membership-payment.events}'e gider;
 * rezervasyonun topic'ine hiçbir şey yazılmaz.
 */
@SpringBootTest
@Import(MembershipPaymentsIT.Topics.class)
class MembershipPaymentsIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    /** Topic'i üreticisi (membership) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic membershipPaymentCommandsForTest() {
            return TopicBuilder.name("membership-payment.commands")
                    .partitions(3)
                    .build();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    @Autowired
    JdbcClient jdbc;

    final String membership = UUID.randomUUID().toString();

    /** Kabul ölçütü: tekrarlanan komut parayı bir kez alır; rezervasyonun sözleşmesine (payment.events) dokunmaz. */
    @Test
    void aRepeatedChargeTakesTheMoneyOnceAndLeavesTheBookingTopicAlone() throws Exception {
        charge(1, "card", "k1");
        charge(1, "card", "k1");

        List<MembershipPaymentEvent> events = events(2);

        assertThat(events)
                .extracting(MembershipPaymentEvent::getType)
                .containsOnly(MembershipPaymentEventType.CAPTURED);
        assertThat(events).extracting(MembershipPaymentEvent::getRequestKey).containsOnly("k1");
        assertThat(events)
                .extracting(MembershipPaymentEvent::getPaymentId)
                .doesNotContainNull()
                .containsOnly(events.getFirst().getPaymentId());
        assertThat(stored()).containsExactly("1 CAPTURED k1");
        assertThat(jdbc.sql("select distinct topic from outbox_event where message_key = :key")
                        .param("key", membership)
                        .query(String.class)
                        .list())
                .containsExactly("membership-payment.events");
    }

    /** Reddedilen dönem yeni anahtarla ödenir; alınmış dönemin ikinci anahtarı para almaz, sonraki dönem ayrı ödenir. */
    @Test
    void onePeriodHasOneActivePaymentAndTheNextIsSeparate() throws Exception {
        charge(1, "card-declined", "k1");
        charge(1, "card", "k2");
        charge(1, "card", "k3");
        charge(2, "card", "k4");

        assertThat(events(3))
                .extracting(event -> event.getPeriod() + " " + event.getType() + " " + event.getRequestKey())
                .containsExactly("1 DECLINED k1", "1 CAPTURED k2", "2 CAPTURED k4");
        assertThat(stored()).containsExactlyInAnyOrder("1 DECLINED k1", "1 CAPTURED k2", "2 CAPTURED k4");
    }

    /** Göç: ödemenin tam bir konusu var; ikisi birden, hiçbiri ya da dönemsiz üyelik yazılamaz. */
    @Test
    void theDatabaseRefusesAPaymentWithoutExactlyOneSubject() {
        UUID id = UUID.randomUUID();

        refused(null, null, null);
        refused(id, id, 1);
        refused(null, id, null);
        refused(id, null, 1);
        refused(null, id, 0);
    }

    private void refused(@Nullable UUID booking, @Nullable UUID subject, @Nullable Integer period) {
        assertThatThrownBy(() -> jdbc.sql("""
                                insert into payment (id, booking_id, membership_id, membership_period, customer_id, provider_id,
                                                     amount, currency, method, status, created_at, updated_at)
                                values (gen_random_uuid(), cast(:booking as uuid), cast(:membership as uuid),
                                        cast(:period as integer), gen_random_uuid(), gen_random_uuid(), 10, 'TRY', 'card',
                                        'PENDING', now(), now())""")
                        .param("booking", booking)
                        .param("membership", subject)
                        .param("period", period)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("payment_subject_check");
    }

    private void charge(int period, String method, String key) throws Exception {
        var command = MembershipPaymentCommand.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(MembershipPaymentCommandType.CHARGE)
                .setIssuedAt(Instant.now())
                .setMembershipId(membership)
                .setPeriod(period)
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(UUID.randomUUID().toString())
                .setAmount(new Money(new BigDecimal("149.90"), "TRY"))
                .setMethod(method)
                .setRequestKey(membership + key)
                .build();
        kafka.send("membership-payment.commands", membership, command).get(10, TimeUnit.SECONDS);
    }

    private List<String> stored() {
        return jdbc.sql("""
                        select membership_period || ' ' || status || ' ' || replace(request_key, :id, '') from payment
                         where membership_id = cast(:id as uuid) and booking_id is null""")
                .param("id", membership)
                .query((rs, _) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }

    /** Üyeliğin ödeme olayları, yayın sırasıyla; anahtardan üyeliğin kimliği çıkarılmış. */
    private List<MembershipPaymentEvent> events(int expected) {
        List<MembershipPaymentEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer = consumers.createConsumer("membership-it-" + UUID.randomUUID(), "it", null)) {
            consumer.subscribe(List.of("membership-payment.events"));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (membership.equals(record.key())) {
                        var event = (MembershipPaymentEvent) Objects.requireNonNull(record.value());
                        found.add(MembershipPaymentEvent.newBuilder(event)
                                .setRequestKey(event.getRequestKey().replace(membership, ""))
                                .build());
                    }
                }
            }
        }
        assertThat(found)
                .as("membership-payment.events, anahtar %s", membership)
                .hasSize(expected);
        return found;
    }
}
