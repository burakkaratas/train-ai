package com.reservation.saga;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.events.saga.BookingCommand;
import com.reservation.events.saga.BookingCommandType;
import com.reservation.events.saga.InventoryCommand;
import com.reservation.events.saga.InventoryCommandType;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.events.saga.PaymentCommandType;
import com.reservation.platform.test.ReservationKeycloak;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Ödeme ve iptal saga'ları uçtan uca (ADR-0076, ADR-0094): gerçek Kafka ve Apicurio Registry, PostgreSQL. Test katılımcıların olaylarını
 * yayınlar ({@link SagaTopics}), saga'nın komutlarını topic'ten okur; saga'nın satırı ve geçiş günlüğü tablodan.
 *
 * <p>Topic'ler bağlam boyunca paylaşılır: her test yalnızca kendi rezervasyonunun anahtarına bakar.
 */
@SpringBootTest
@Import(SagaTopics.class)
class SagaFlowIT {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    SagaTopics.Participants participants;

    @Autowired
    JdbcClient jdbc;

    final String booking = UUID.randomUUID().toString();
    final String payment = UUID.randomUUID().toString();

    /** İstek, para, satış: CHARGE, CONFIRM_SALE ve CONFIRM sırayla; saga CONFIRMED, günlükte üç geçiş. */
    @Test
    void aPaidAndSoldBookingIsConfirmed() {
        participants.paymentRequested(booking, "key-" + booking);
        PaymentCommand charge = single(participants.commands("payment.commands", booking, PaymentCommand.class, 1));
        assertThat(charge.getType()).isEqualTo(PaymentCommandType.CHARGE);
        assertThat(Objects.requireNonNull(charge.getCharge()).getRequestKey()).isEqualTo("key-" + booking);

        participants.payment(booking, PaymentEventType.CAPTURED, payment, null);
        InventoryCommand sale = single(participants.commands("inventory.commands", booking, InventoryCommand.class, 1));
        assertThat(sale.getType()).isEqualTo(InventoryCommandType.CONFIRM_SALE);
        assertThat(sale.getPaymentId()).isEqualTo(payment);

        participants.sale(booking, SaleEventType.SOLD, payment);
        BookingCommand confirm = single(participants.commands("booking.commands", booking, BookingCommand.class, 1));
        assertThat(confirm.getType()).isEqualTo(BookingCommandType.CONFIRM);
        assertThat(confirm.getPaymentId()).isEqualTo(payment);

        assertThat(status()).isEqualTo("CONFIRMED");
        assertThat(steps())
                .containsExactly(
                        "- CHARGING Charge",
                        "CHARGING CONFIRMING_SALE ConfirmSale",
                        "CONFIRMING_SALE CONFIRMED ConfirmBooking");
    }

    /** Satılamadı: REFUND, iade gelince FAIL; saga FAILED. */
    @Test
    void aRejectedSaleIsRefundedAndTheBookingFails() {
        participants.paymentRequested(booking, "key-" + booking);
        participants.commands("payment.commands", booking, PaymentCommand.class, 1);
        participants.payment(booking, PaymentEventType.CAPTURED, payment, null);
        participants.commands("inventory.commands", booking, InventoryCommand.class, 1);

        participants.sale(booking, SaleEventType.REJECTED, payment);
        List<PaymentCommand> payments = participants.commands("payment.commands", booking, PaymentCommand.class, 2);
        assertThat(payments)
                .extracting(PaymentCommand::getType)
                .containsExactly(PaymentCommandType.CHARGE, PaymentCommandType.REFUND);
        assertThat(payments.getLast().getPaymentId()).isEqualTo(payment);

        participants.payment(booking, PaymentEventType.REFUNDED, payment, null);
        BookingCommand fail = single(participants.commands("booking.commands", booking, BookingCommand.class, 1));
        assertThat(fail.getType()).isEqualTo(BookingCommandType.FAIL);
        assertThat(status()).isEqualTo("FAILED");
    }

    /**
     * Ret: REOPEN, nedeniyle; saga biter. Aynı istek tekrar gelirse ikinci saga açılmaz; müşteri yeni anahtarla öderse
     * yeni saga açılır.
     */
    @Test
    void aDeclinedPaymentReopensTheBookingAndANewRequestStartsAgain() {
        participants.paymentRequested(booking, "key-" + booking);
        participants.commands("payment.commands", booking, PaymentCommand.class, 1);

        participants.payment(booking, PaymentEventType.DECLINED, payment, "INSUFFICIENT_FUNDS");
        BookingCommand reopen = single(participants.commands("booking.commands", booking, BookingCommand.class, 1));
        assertThat(reopen.getType()).isEqualTo(BookingCommandType.REOPEN);
        assertThat(reopen.getReason()).isEqualTo("INSUFFICIENT_FUNDS");

        participants.paymentRequested(booking, "key-" + booking);
        participants.paymentRequested(booking, "key2-" + booking);
        List<PaymentCommand> charges = participants.commands("payment.commands", booking, PaymentCommand.class, 2);
        assertThat(charges)
                .extracting(
                        command -> Objects.requireNonNull(command.getCharge()).getRequestKey())
                .containsExactly("key-" + booking, "key2-" + booking);
        assertThat(jdbc.sql("select status from saga where booking_id = cast(:id as uuid) order by created_at, id")
                        .param("id", booking)
                        .query(String.class)
                        .list())
                .containsExactly("PAYMENT_FAILED", "CHARGING");
    }

    /** İptal (ADR-0094): onaylı rezervasyona RELEASE_SALE, geri alınınca REFUND, iade gelince CANCEL; saga CANCELLED. */
    @Test
    void aCancelledBookingIsReleasedRefundedAndCancelled() {
        confirmed();

        participants.cancelRequested(booking, payment, 3);
        List<InventoryCommand> inventory =
                participants.commands("inventory.commands", booking, InventoryCommand.class, 2);
        assertThat(inventory.getLast().getType()).isEqualTo(InventoryCommandType.RELEASE_SALE);
        assertThat(inventory.getLast().getReason()).isEqualTo("CUSTOMER");
        assertThat(inventory.getLast().getPaymentId()).isEqualTo(payment);

        participants.sale(booking, SaleEventType.RELEASED, payment);
        List<PaymentCommand> payments = participants.commands("payment.commands", booking, PaymentCommand.class, 2);
        assertThat(payments.getLast().getType()).isEqualTo(PaymentCommandType.REFUND);

        participants.payment(booking, PaymentEventType.REFUNDED, payment, null);
        List<BookingCommand> bookings = participants.commands("booking.commands", booking, BookingCommand.class, 2);
        assertThat(bookings.getLast().getType()).isEqualTo(BookingCommandType.CANCEL);
        assertThat(bookings.getLast().getPaymentId()).isEqualTo(payment);

        assertThat(status()).isEqualTo("CANCELLED");
        assertThat(steps())
                .containsSequence(
                        "- RELEASING_SALE ReleaseSale",
                        "RELEASING_SALE REFUNDING_CANCELLATION Refund",
                        "REFUNDING_CANCELLATION CANCELLED CancelBooking");
        assertThat(jdbc.sql("select cancellation from saga where booking_id = cast(:id as uuid) order by created_at")
                        .param("id", booking)
                        .query(String.class)
                        .list())
                .containsExactly(null, "CUSTOMER");
    }

    /** inventory geri almayı reddetti (başlamış): iade yok, KEEP nedeniyle; saga CANCEL_REJECTED. */
    @Test
    void aRejectedReleaseKeepsTheBooking() {
        confirmed();

        participants.cancelRequested(booking, payment, 3);
        participants.commands("inventory.commands", booking, InventoryCommand.class, 2);
        participants.sale(booking, SaleEventType.RELEASE_REJECTED, payment);

        List<BookingCommand> bookings = participants.commands("booking.commands", booking, BookingCommand.class, 2);
        assertThat(bookings.getLast().getType()).isEqualTo(BookingCommandType.KEEP);
        assertThat(bookings.getLast().getReason()).isEqualTo("INV-BUS-0021");
        assertThat(status()).isEqualTo("CANCEL_REJECTED");
        assertThat(participants.commands("payment.commands", booking, PaymentCommand.class, 2, Duration.ofSeconds(3)))
                .hasSize(1);
    }

    /** Ödeme saga'sını sonuna götürür: CONFIRMED, üç komut. */
    private void confirmed() {
        participants.paymentRequested(booking, "key-" + booking);
        participants.commands("payment.commands", booking, PaymentCommand.class, 1);
        participants.payment(booking, PaymentEventType.CAPTURED, payment, null);
        participants.commands("inventory.commands", booking, InventoryCommand.class, 1);
        participants.sale(booking, SaleEventType.SOLD, payment);
        participants.commands("booking.commands", booking, BookingCommand.class, 1);
        assertThat(status()).isEqualTo("CONFIRMED");
    }

    /** Tekrar gelen ve beklenmeyen yanıt saga'yı ilerletmez, komut yazmaz. */
    @Test
    void aRepeatedReplyIsHarmless() {
        participants.paymentRequested(booking, "key-" + booking);
        participants.commands("payment.commands", booking, PaymentCommand.class, 1);
        participants.payment(booking, PaymentEventType.CAPTURED, payment, null);
        participants.payment(booking, PaymentEventType.CAPTURED, payment, null);
        participants.sale(booking, SaleEventType.SOLD, UUID.randomUUID().toString());
        participants.sale(booking, SaleEventType.SOLD, payment);

        participants.commands("booking.commands", booking, BookingCommand.class, 1);
        assertThat(participants.commands(
                        "inventory.commands", booking, InventoryCommand.class, 2, Duration.ofSeconds(3)))
                .hasSize(1);
        assertThat(status()).isEqualTo("CONFIRMED");
    }

    private String status() {
        Instant deadline = Instant.now().plus(SagaTopics.WAIT);
        String status = "";
        while (Instant.now().isBefore(deadline)) {
            status = jdbc.sql(
                            "select status from saga where booking_id = cast(:id as uuid) order by created_at desc limit 1")
                    .param("id", booking)
                    .query(String.class)
                    .single();
            if (!List.of("CHARGING", "CONFIRMING_SALE", "REFUNDING", "RELEASING_SALE", "REFUNDING_CANCELLATION")
                    .contains(status)) {
                return status;
            }
            pause();
        }
        return status;
    }

    private List<String> steps() {
        return jdbc.sql("""
                        select coalesce(s.from_status, '-') || ' ' || s.to_status || ' ' || s.command
                          from saga_step s join saga g on g.id = s.saga_id
                         where g.booking_id = cast(:id as uuid) order by s.id""")
                .param("id", booking)
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }

    private static <T> T single(List<T> found) {
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private static void pause() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
