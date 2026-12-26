package com.reservation.booking.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.CancellationOutcomes;
import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.saga.BookingCommand;
import com.reservation.events.saga.BookingCommandType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Saga'nın komutlarından use case'e (ADR-0076, ADR-0094); sözleşme testinin kapsamadığı durumlar. */
class BookingCommandListenerTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final UUID BOOKING = UUID.randomUUID();
    static final UUID PAYMENT = UUID.randomUUID();

    final Recording outcomes = new Recording();
    final BookingCommandListener listener = new BookingCommandListener(outcomes, outcomes);

    @Test
    void aReopenCarriesItsReasonOrTheUnreachableProvider() {
        listener.on(command(BookingCommandType.REOPEN, null, "INSUFFICIENT_FUNDS"));
        listener.on(command(BookingCommandType.REOPEN, null, null));

        assertThat(outcomes.calls)
                .containsExactly(
                        "failed " + BOOKING + " INSUFFICIENT_FUNDS",
                        "failed " + BOOKING + " " + Booking.PROVIDER_UNREACHABLE);
    }

    @Test
    void aConfirmAndAFailCloseTheBooking() {
        listener.on(command(BookingCommandType.CONFIRM, PAYMENT, null));
        listener.on(command(BookingCommandType.FAIL, PAYMENT, null));

        assertThat(outcomes.calls)
                .containsExactly("sold " + BOOKING + " " + PAYMENT, "refunded " + BOOKING + " " + PAYMENT);
    }

    /** İptal saga'sının sonuçları (ADR-0094): CANCEL ödemesiyle iptal eder, KEEP nedeniyle onaylı bırakır. */
    @Test
    void aCancelAndAKeepEndTheCancellation() {
        listener.on(command(BookingCommandType.CANCEL, PAYMENT, null));
        listener.on(command(BookingCommandType.KEEP, null, "INV-BUS-0021"));

        assertThat(outcomes.calls)
                .containsExactly("cancelled " + BOOKING + " " + PAYMENT, "kept " + BOOKING + " INV-BUS-0021");
    }

    /** Ödemesiz CONFIRM, FAIL ya da CANCEL, nedensiz KEEP (saga'nın hatası) ve tanınmayan tür (şema evrimi) atlanır. */
    @Test
    void commandsThatCannotBeAppliedAreSkipped() {
        listener.on(command(BookingCommandType.CONFIRM, null, null));
        listener.on(command(BookingCommandType.FAIL, null, null));
        listener.on(command(BookingCommandType.CANCEL, null, null));
        listener.on(command(BookingCommandType.KEEP, null, null));
        listener.on(command(BookingCommandType.UNKNOWN, PAYMENT, null));

        assertThat(outcomes.calls).isEmpty();
    }

    private static BookingCommand command(BookingCommandType type, @Nullable UUID paymentId, @Nullable String reason) {
        return BookingCommand.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setIssuedAt(NOW)
                .setSagaId(UUID.randomUUID().toString())
                .setBookingId(BOOKING.toString())
                .setPaymentId(paymentId == null ? null : paymentId.toString())
                .setReason(reason)
                .build();
    }

    /** Sonuç portunun kaydedicisi. */
    static final class Recording implements PaymentOutcomes, CancellationOutcomes {

        final List<String> calls = new ArrayList<>();

        @Override
        public void paymentFailed(BookingId id, String reason) {
            calls.add("failed " + id.value() + " " + reason);
        }

        @Override
        public void sold(BookingId id, UUID paymentId) {
            calls.add("sold " + id.value() + " " + paymentId);
        }

        @Override
        public void refunded(BookingId id, UUID paymentId) {
            calls.add("refunded " + id.value() + " " + paymentId);
        }

        @Override
        public void cancelled(BookingId id, UUID paymentId) {
            calls.add("cancelled " + id.value() + " " + paymentId);
        }

        @Override
        public void kept(BookingId id, String reason) {
            calls.add("kept " + id.value() + " " + reason);
        }
    }
}
