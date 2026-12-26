package com.reservation.saga.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Reply;
import java.math.BigDecimal;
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
 * saga'nın dinleyicileri (ADR-0076), katılımcıların saga için yazdığı olay sözleşmelerine karşı
 * ({@code booking-service/.../contracts/saga}, {@code payment-service/.../contracts/saga/events},
 * {@code inventory-service/.../contracts/saga/events}): ödeme isteği saga'yı başlatır, ödemenin ve satışın sonucu onu
 * ilerletir; iptal isteği iptal saga'sını başlatır, geri almanın sonucu onu ilerletir (ADR-0094). Broker, kayıt servisi
 * ve Docker yok; giriş portu kaydedici.
 */
@SpringBootTest(
        classes = SagaReplyContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {"com.reservation:booking-service", "com.reservation:payment-service", "com.reservation:inventory-service"
        },
        generateStubs = true)
class SagaReplyContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingSagas sagas;

    @BeforeEach
    void clear() {
        sagas.started.clear();
        sagas.cancellations.clear();
        sagas.replies.clear();
    }

    /** Ödeme isteği saga'yı bütün komutların ihtiyacıyla başlatır: tutar, müşteri, sağlayıcı, anahtar, ayırma. */
    @Test
    void aPaymentRequestStartsTheSaga() {
        assertThat(trigger.trigger("payment_requested")).isTrue();

        assertThat(sagas.started)
                .singleElement()
                .usingRecursiveComparison()
                // Stub tutarı sayı olarak yazar (480.0); ölçek değil değer karşılaştırılır.
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(new BookingSnapshot(
                        id("b3"),
                        UUID.fromString("44444444-4444-4444-8444-444444444444"),
                        id("a1"),
                        new BigDecimal("480.00"),
                        "TRY",
                        "card",
                        "0193f0a0-0000-3000-8000-0000000000e3",
                        new Allocation.Quantity(id("c3"), "FLOOR", id("d3"))));
    }

    @Test
    void thePaymentsOutcomesAreReplies() {
        assertThat(trigger.trigger("payment_captured")).isTrue();
        assertThat(trigger.trigger("payment_declined")).isTrue();
        assertThat(trigger.trigger("payment_failed")).isTrue();
        assertThat(trigger.trigger("payment_refunded")).isTrue();

        assertThat(sagas.replies)
                .containsExactly(
                        new Answer(id("b3"), new Reply.Captured(id("93"))),
                        new Answer(id("b4"), new Reply.Declined("INSUFFICIENT_FUNDS")),
                        new Answer(id("b6"), new Reply.PaymentFailed()),
                        new Answer(id("b5"), new Reply.Refunded(id("95"))));
    }

    @Test
    void theSalesOutcomesAreReplies() {
        assertThat(trigger.trigger("hold_sold")).isTrue();
        assertThat(trigger.trigger("sale_rejected")).isTrue();

        assertThat(sagas.replies)
                .containsExactly(
                        new Answer(id("b3"), new Reply.Sold(id("93"))),
                        new Answer(id("b5"), new Reply.Rejected(id("95"))));
    }

    /** İptal isteği (ADR-0094) iptal saga'sını ödemesiyle, nedeniyle ve rezervasyon+sürüm anahtarıyla başlatır. */
    @Test
    void aCancellationRequestStartsTheCancellation() {
        assertThat(trigger.trigger("cancel_requested")).isTrue();

        assertThat(sagas.started).isEmpty();
        assertThat(sagas.cancellations)
                .singleElement()
                .usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(new Cancellation(
                        new BookingSnapshot(
                                id("b8"),
                                UUID.fromString("44444444-4444-4444-8444-444444444444"),
                                id("a1"),
                                new BigDecimal("1200.00"),
                                "TRY",
                                null,
                                "cancel:" + id("b8") + ":4",
                                new Allocation.Range(id("f1"), id("d8"))),
                        id("98"),
                        "CUSTOMER"));
    }

    @Test
    void theReleaseOutcomesAreReplies() {
        assertThat(trigger.trigger("sale_released")).isTrue();
        assertThat(trigger.trigger("release_rejected")).isTrue();

        assertThat(sagas.replies)
                .containsExactly(
                        new Answer(id("b8"), new Reply.Released(id("98"))),
                        new Answer(id("b9"), new Reply.ReleaseRejected(id("99"), "INV-BUS-0021")));
    }

    private static UUID id(String suffix) {
        return UUID.fromString(PREFIX + suffix);
    }

    record Answer(UUID bookingId, Reply reply) {}

    record Cancellation(BookingSnapshot booking, UUID paymentId, String reason) {}

    /** Giriş portunun kaydedicisi. */
    static final class RecordingSagas implements Sagas {

        final List<BookingSnapshot> started = new CopyOnWriteArrayList<>();
        final List<Cancellation> cancellations = new CopyOnWriteArrayList<>();
        final List<Answer> replies = new CopyOnWriteArrayList<>();

        @Override
        public void start(BookingSnapshot booking) {
            started.add(booking);
        }

        @Override
        public void startCancellation(BookingSnapshot booking, UUID paymentId, String reason) {
            cancellations.add(new Cancellation(booking, paymentId, reason));
        }

        @Override
        public void reply(UUID bookingId, Reply reply) {
            replies.add(new Answer(bookingId, reply));
        }

        @Override
        public int resendOverdue() {
            throw new UnsupportedOperationException("dinleyici zaman aşımı işi çalıştırmaz");
        }
    }

    /** Dinleyiciler, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({BookingEventListener.class, PaymentEventListener.class, SaleEventListener.class})
    static class Slice {

        @Bean
        RecordingSagas sagas() {
            return new RecordingSagas();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(
                BookingEventListener bookings, PaymentEventListener payments, SaleEventListener sales) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    BookingEventListener.TOPIC,
                    payload -> bookings.on(ConsumerMessages.read(payload, BookingEvent.class)),
                    PaymentEventListener.TOPIC,
                    payload -> payments.on(ConsumerMessages.read(payload, PaymentEvent.class)),
                    SaleEventListener.TOPIC,
                    payload -> sales.on(ConsumerMessages.read(payload, SaleEvent.class))));
        }
    }
}
