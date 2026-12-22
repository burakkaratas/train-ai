package com.reservation.booking.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** payment'ın ve inventory'nin olaylarından use case'e (ADR-0074); sözleşme testinin kapsamadığı türler. */
class OutcomeListenersTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID BOOKING = UUID.randomUUID();
    static final UUID PAYMENT = UUID.randomUUID();

    final Recording outcomes = new Recording();
    final PaymentEventListener payments = new PaymentEventListener(outcomes);
    final SaleEventListener sales = new SaleEventListener(outcomes);

    @Test
    void aDeclineCarriesItsReasonOrADefault() {
        payments.on(payment(PaymentEventType.DECLINED, "INSUFFICIENT_FUNDS"));
        payments.on(payment(PaymentEventType.DECLINED, null));

        assertThat(outcomes.calls)
                .containsExactly("failed " + BOOKING + " INSUFFICIENT_FUNDS", "failed " + BOOKING + " declined");
    }

    /** Sağlayıcıya ulaşılamadı: para alınmadı, müşteri yeniden dener. */
    @Test
    void anUnreachableProviderIsAFailedPayment() {
        payments.on(payment(PaymentEventType.FAILED, null));

        assertThat(outcomes.calls).containsExactly("failed " + BOOKING + " " + Booking.PROVIDER_UNREACHABLE);
    }

    @Test
    void aRefundAndASaleCloseTheBooking() {
        payments.on(payment(PaymentEventType.REFUNDED, null));
        sales.on(sale(SaleEventType.SOLD));

        assertThat(outcomes.calls)
                .containsExactly("refunded " + BOOKING + " " + PAYMENT, "sold " + BOOKING + " " + PAYMENT);
    }

    /** Alınan para satışın, reddedilen satış iadenin işi; tanınmayan tür (şema evrimi) atlanır. */
    @Test
    void eventsForOthersAreSkipped() {
        payments.on(payment(PaymentEventType.CAPTURED, null));
        payments.on(payment(PaymentEventType.UNKNOWN, null));
        sales.on(sale(SaleEventType.REJECTED));
        sales.on(sale(SaleEventType.UNKNOWN));

        assertThat(outcomes.calls).isEmpty();
    }

    private static PaymentEvent payment(PaymentEventType type, @Nullable String reason) {
        return new PaymentEvent(
                UUID.randomUUID().toString(), type, NOW, BOOKING.toString(), PAYMENT.toString(), reason);
    }

    private static SaleEvent sale(SaleEventType type) {
        return new SaleEvent(
                UUID.randomUUID().toString(),
                type,
                NOW,
                BOOKING.toString(),
                PAYMENT.toString(),
                UUID.randomUUID().toString(),
                type == SaleEventType.REJECTED ? "INV-BUS-0012" : null);
    }

    static class Recording implements PaymentOutcomes {

        final List<String> calls = new ArrayList<>();

        @Override
        public void paymentFailed(BookingId id, String reason) {
            calls.add("failed " + id + " " + reason);
        }

        @Override
        public void sold(BookingId id, UUID paymentId) {
            calls.add("sold " + id + " " + paymentId);
        }

        @Override
        public void refunded(BookingId id, UUID paymentId) {
            calls.add("refunded " + id + " " + paymentId);
        }
    }
}
