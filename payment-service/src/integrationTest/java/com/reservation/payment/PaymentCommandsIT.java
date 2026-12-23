package com.reservation.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.events.saga.Charge;
import com.reservation.events.saga.Money;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.events.saga.PaymentCommandType;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Orkestrasyonda payment (ADR-0076), uçtan uca: gerçek Kafka ve Apicurio Registry, PostgreSQL, benzetimli sağlayıcı.
 * Saga'nın CHARGE komutu ({@code payment.commands}) parayı alır, sonuç {@code payment.events}'e yayınlanır; REFUND
 * alınmış parayı iade eder.
 *
 * <p>Topic'ler uygulamanın bağlamı boyunca paylaşılır: her test yalnızca kendi rezervasyonunun anahtarına bakar.
 */
@SpringBootTest
@Import(PaymentCommandsIT.Topics.class)
class PaymentCommandsIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    /** Topic'i üreticisi (saga) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic paymentCommandsForTest() {
            return TopicBuilder.name("payment.commands").partitions(3).build();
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

    final String booking = UUID.randomUUID().toString();

    @Test
    void aRequestedPaymentIsCapturedAndPublished() throws Exception {
        requested("card", "key-" + booking);

        PaymentEvent captured = eventsOf(1).getFirst();

        assertThat(captured.getType()).isEqualTo(PaymentEventType.CAPTURED);
        assertThat(captured.getDeclineReason()).isNull();
        assertThat(stored()).containsExactly("CAPTURED key-" + booking);
        assertThat(captured.getPaymentId()).isEqualTo(paymentId());
    }

    @Test
    void aDeclinedRequestIsPublishedWithItsReason() throws Exception {
        requested("card-declined", "key-" + booking);

        PaymentEvent declined = eventsOf(1).getFirst();

        assertThat(declined.getType()).isEqualTo(PaymentEventType.DECLINED);
        assertThat(declined.getDeclineReason()).isEqualTo("CARD_DECLINED");
    }

    /** Sağlayıcıya ulaşılamadı: para alınmadı, FAILED; olay DLT'ye gitmez (yeniden deneme ikinci ödeme açardı). */
    @Test
    void anUnreachableProviderIsPublishedAsFailed() throws Exception {
        requested("card-unavailable", "key-" + booking);

        assertThat(eventsOf(1).getFirst().getType()).isEqualTo(PaymentEventType.FAILED);
        assertThat(stored()).containsExactly("FAILED key-" + booking);
    }

    /** Komut en az bir kez gelir, saga süresi geçeni yeniden gönderir: ikincisi para almaz, sonucu yeniden yayınlar. */
    @Test
    void aRepeatedRequestIsNotChargedAgain() throws Exception {
        requested("card", "key-" + booking);
        eventsOf(1);
        requested("card", "key-" + booking);

        List<PaymentEvent> events = eventsOf(2);

        assertThat(events).extracting(PaymentEvent::getType).containsOnly(PaymentEventType.CAPTURED);
        assertThat(events).extracting(PaymentEvent::getPaymentId).containsOnly(paymentId());
        assertThat(events).extracting(PaymentEvent::getEventId).doesNotHaveDuplicates();
        assertThat(stored()).hasSize(1);
    }

    /** inventory satamadı: saga iadeyi komut eder, REFUNDED yayınlanır; tekrar gelen REFUND sonucu yeniden yayınlar. */
    @Test
    void aRefundCommandRefundsThePayment() throws Exception {
        requested("card", "key-" + booking);
        eventsOf(1);

        refund(paymentId());
        refund(paymentId());

        List<PaymentEvent> events = eventsOf(3);
        assertThat(events.subList(1, 3)).extracting(PaymentEvent::getType).containsOnly(PaymentEventType.REFUNDED);
        assertThat(stored()).containsExactly("REFUNDED key-" + booking);
    }

    /** İade edilemeyen ödeme (alınmamış): komut uygulanmaz, olay yok, DLT'ye de gitmez. */
    @Test
    void aRefundOfAnUncapturedPaymentIsSkipped() throws Exception {
        requested("card-declined", "key-" + booking);
        eventsOf(1);

        refund(paymentId());
        requested("card-declined", "key-" + booking);

        assertThat(eventsOf(2)).extracting(PaymentEvent::getType).containsOnly(PaymentEventType.DECLINED);
        assertThat(stored()).containsExactly("DECLINED key-" + booking);
    }

    private void requested(String method, String key) throws Exception {
        send(command(PaymentCommandType.CHARGE)
                .setCharge(Charge.newBuilder()
                        .setCustomerId(UUID.randomUUID().toString())
                        .setProviderId(UUID.randomUUID().toString())
                        .setAmount(new Money(new BigDecimal("480.00"), "TRY"))
                        .setMethod(method)
                        .setRequestKey(key)
                        .build())
                .build());
    }

    private void refund(String paymentId) throws Exception {
        send(command(PaymentCommandType.REFUND).setPaymentId(paymentId).build());
    }

    private PaymentCommand.Builder command(PaymentCommandType type) {
        return PaymentCommand.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setIssuedAt(Instant.now())
                .setSagaId(UUID.randomUUID().toString())
                .setBookingId(booking);
    }

    private void send(PaymentCommand command) throws Exception {
        kafka.send("payment.commands", booking, command).get(10, TimeUnit.SECONDS);
    }

    private List<String> stored() {
        return jdbc.sql("select status || ' ' || request_key from payment where booking_id = cast(:id as uuid)")
                .param("id", booking)
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }

    private String paymentId() {
        return jdbc.sql("select cast(id as text) from payment where booking_id = cast(:id as uuid)")
                .param("id", booking)
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .single();
    }

    /** Rezervasyonun ödeme olayları, yayın sırasıyla; yeni bir tüketici grubuyla topic'in başından. */
    private List<PaymentEvent> eventsOf(int expected) {
        List<PaymentEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer =
                consumers.createConsumer("payment-events-it-" + UUID.randomUUID(), "payment-events-it", null)) {
            consumer.subscribe(List.of("payment.events"));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (booking.equals(record.key())) {
                        found.add((PaymentEvent) Objects.requireNonNull(record.value()));
                    }
                }
            }
        }
        assertThat(found).as("payment.events, anahtar %s", booking).hasSize(expected);
        return found;
    }
}
