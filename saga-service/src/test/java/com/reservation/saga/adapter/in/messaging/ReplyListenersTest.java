package com.reservation.saga.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Reply;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Katılımcıların olaylarından saga'nın girişlerine (ADR-0076); sözleşme testinin kapsamadığı durumlar. */
class ReplyListenersTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final String BOOKING = UUID.randomUUID().toString();
    static final String PAYMENT = UUID.randomUUID().toString();

    final Recording sagas = new Recording();

    /** Ödeme isteği dışındaki rezervasyon olayları saga'yı ilgilendirmez; isteğin ayrıntısı yoksa da atlanır. */
    @Test
    void onlyAPaymentRequestStartsASaga() {
        BookingEventListener listener = new BookingEventListener(sagas);
        UUID event = UUID.randomUUID();
        UUID hold = UUID.randomUUID();

        listener.on(booking(BookingEventType.CREATED, new SlotAllocation(event.toString(), hold.toString()), null));
        listener.on(booking(
                BookingEventType.PAYMENT_REQUESTED, new SlotAllocation(event.toString(), hold.toString()), null));
        listener.on(booking(
                BookingEventType.PAYMENT_REQUESTED,
                new SlotAllocation(event.toString(), hold.toString()),
                new PaymentRequest("card", "k")));
        listener.on(booking(
                BookingEventType.PAYMENT_REQUESTED,
                new RangeAllocation(event.toString(), hold.toString()),
                new PaymentRequest("card", "k2")));

        assertThat(sagas.started)
                .extracting(BookingSnapshot::allocation)
                .containsExactly(new Allocation.Slot(event, hold), new Allocation.Range(event, hold));
    }

    @Test
    void aDeclineWithoutAReasonAndUnknownTypesAreHandled() {
        PaymentEventListener payments = new PaymentEventListener(sagas);
        SaleEventListener sales = new SaleEventListener(sagas);

        payments.on(payment(PaymentEventType.DECLINED));
        payments.on(payment(PaymentEventType.UNKNOWN));
        sales.on(new SaleEvent(
                UUID.randomUUID().toString(), SaleEventType.UNKNOWN, NOW, BOOKING, PAYMENT, "h", null, null, null));

        assertThat(sagas.replies).containsExactly(new Reply.Declined(PaymentEventListener.DECLINED));
    }

    private static BookingEvent booking(BookingEventType type, Object allocation, @Nullable PaymentRequest payment) {
        return new BookingEvent(
                UUID.randomUUID().toString(),
                type,
                NOW,
                BOOKING,
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                allocation,
                new Money(new BigDecimal("1.00"), "TRY"),
                NOW,
                new Recipient(null, "tr"),
                payment,
                2L);
    }

    private static PaymentEvent payment(PaymentEventType type) {
        return new PaymentEvent(UUID.randomUUID().toString(), type, NOW, BOOKING, PAYMENT, null, null, null, 2L);
    }

    static final class Recording implements Sagas {

        final List<BookingSnapshot> started = new ArrayList<>();
        final List<Reply> replies = new ArrayList<>();

        @Override
        public void start(BookingSnapshot booking) {
            started.add(booking);
        }

        @Override
        public void reply(UUID bookingId, Reply reply) {
            replies.add(reply);
        }

        @Override
        public int resendOverdue() {
            return 0;
        }
    }
}
