package com.reservation.booking.adapter.out.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.out.Payments.ActivePayment;
import com.reservation.booking.application.port.out.Payments.Charge;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class HttpPaymentsTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    static final UUID AYSE = UUID.randomUUID();
    static final UUID ORHAN = UUID.randomUUID();
    static final HoldRef HOLD = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
    static final Booking BOOKING = Booking.open(
            BookingId.newId(NOW.toEpochMilli()),
            AYSE,
            HOLD,
            new HoldQuote(HOLD.holdId(), AYSE, ORHAN, Money.of(new BigDecimal("750.00"), "TRY"), NOW.plusSeconds(600)),
            NOW);

    final Client client = new Client();
    final HttpPayments payments = new HttpPayments(client);

    @Test
    void theBookingsPriceIsChargedWithTheKey() {
        Charge charge = payments.charge(BOOKING, "card", "key-1");

        assertThat(charge).isEqualTo(new Charge(client.id, null));
        assertThat(charge.captured()).isTrue();
        assertThat(client.calls)
                .containsExactly("create key-1 "
                        + new PaymentClient.NewPayment(
                                BOOKING.id().value(),
                                AYSE,
                                ORHAN,
                                new PaymentClient.Amount(new BigDecimal("750.00"), "TRY"),
                                "card"));
    }

    @Test
    void aDeclineCarriesItsReason() {
        client.status = "DECLINED";
        client.reason = "INSUFFICIENT_FUNDS";

        Charge charge = payments.charge(BOOKING, "card", "key-1");

        assertThat(charge.captured()).isFalse();
        assertThat(charge.declineReason()).isEqualTo("INSUFFICIENT_FUNDS");

        client.reason = null;
        assertThat(payments.charge(BOOKING, "card", "key-1").declineReason()).isEqualTo("DECLINED");
    }

    @Test
    void anyOtherStatusIsUnexpected() {
        client.status = "REFUNDED";

        assertThatThrownBy(() -> payments.charge(BOOKING, "card", "key-1")).isInstanceOf(SystemException.class);
    }

    @Test
    void aRefundGoesToThePayment() {
        UUID payment = UUID.randomUUID();

        payments.refund(payment);

        assertThat(client.calls).containsExactly("refund " + payment);
    }

    @Test
    void anotherActivePaymentIsABookingConflict() {
        for (String code : new String[] {"PAY-BUS-0001", "PLT-BUS-0005"}) {
            client.failure = rejected(409, code);
            assertThatThrownBy(() -> payments.charge(BOOKING, "card", "key-1"))
                    .isInstanceOfSatisfying(BusinessException.class, failed -> {
                        assertThat(failed.code()).isEqualTo("BKG-BUS-0007");
                        assertThat(failed.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
                    });
        }
    }

    @Test
    void anUnreachableProviderIsTheBookingsBadGateway() {
        client.failure = rejected(502, "PAY-API-0001");

        assertThatThrownBy(() -> payments.charge(BOOKING, "card", "key-1"))
                .isInstanceOfSatisfying(ApiCallException.class, failed -> {
                    assertThat(failed.code()).isEqualTo("BKG-API-0001");
                    assertThat(failed.getCause()).isSameAs(client.failure);
                });
        // İadede para alınmıştı: "para alınmadı" denmez, 502 olduğu gibi kalır.
        ApiCallException refundFailure = client.failure;
        assertThatThrownBy(() -> payments.refund(UUID.randomUUID())).isSameAs(refundFailure);
    }

    @Test
    void anythingElseStaysABadGateway() {
        passedOn(rejected(409, "PAY-BUS-0099"));
        passedOn(rejected(422, "PAY-BUS-0001"));
        passedOn(rejected(500, "PAY-API-0001"));
        passedOn(new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("payment", 409, null, null)));
        passedOn(new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null));
        // İadede "başka ödeme sürüyor" anlamsız: olduğu gibi kalır.
        ApiCallException conflict = rejected(409, "PAY-BUS-0001");
        client.failure = conflict;
        assertThatThrownBy(() -> payments.refund(UUID.randomUUID())).isSameAs(conflict);
    }

    private void passedOn(ApiCallException failure) {
        client.failure = failure;
        assertThatThrownBy(() -> payments.charge(BOOKING, "card", "key-1")).isSameAs(failure);
    }

    private static ApiCallException rejected(int status, String code) {
        return new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("payment", status, code, null));
    }

    /** Etkin ödeme (ADR-0044): reddedilen, başarısız ve iade edilen sayılmaz; sürmekte olan alınmamış sayılır. */
    @Test
    void theActivePaymentIsFoundAmongTheBookingsPayments() {
        UUID captured = UUID.randomUUID();
        client.listed = List.of(
                new PaymentClient.Payment(UUID.randomUUID(), "DECLINED", "CARD_DECLINED"),
                new PaymentClient.Payment(UUID.randomUUID(), "FAILED", null),
                new PaymentClient.Payment(captured, "CAPTURED", null));

        assertThat(payments.active(BOOKING.id())).contains(new ActivePayment(captured, true));
        assertThat(client.calls).containsExactly("list " + BOOKING.id().value());

        UUID pending = UUID.randomUUID();
        client.listed = List.of(new PaymentClient.Payment(pending, "PENDING", null));
        assertThat(payments.active(BOOKING.id())).contains(new ActivePayment(pending, false));

        client.listed = List.of(new PaymentClient.Payment(UUID.randomUUID(), "REFUNDED", null));
        assertThat(payments.active(BOOKING.id())).isEmpty();
    }

    @Test
    void anUnreachablePaymentIsPassedOnWhenLooking() {
        ApiCallException unreachable =
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
        client.failure = unreachable;

        assertThatThrownBy(() -> payments.active(BOOKING.id())).isSameAs(unreachable);
    }

    /** Eski ödemelerin sağlayıcısı (ADR-0057): rezervasyonun kimliğiyle; hata çevrilmez, tur yarıda kalır. */
    @Test
    void theProviderIsAssignedToTheBookingsPayments() {
        payments.assignProvider(BOOKING.id(), ORHAN);

        assertThat(client.calls).containsExactly("assign " + BOOKING.id().value() + " " + ORHAN);

        ApiCallException unreachable =
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
        client.failure = unreachable;
        assertThatThrownBy(() -> payments.assignProvider(BOOKING.id(), ORHAN)).isSameAs(unreachable);
    }

    /** payment'ın yerine: çağrıları yazar, verilen durumu döner ya da verilen hatayı atar. */
    static class Client implements PaymentClient {

        final List<String> calls = new ArrayList<>();
        final UUID id = UUID.randomUUID();
        String status = "CAPTURED";
        List<Payment> listed = List.of();

        @Nullable
        String reason;

        @Nullable
        ApiCallException failure;

        @Override
        public Payment create(String idempotencyKey, NewPayment body) {
            calls.add("create " + idempotencyKey + " " + body);
            return answer();
        }

        @Override
        public Payment refund(UUID paymentId) {
            calls.add("refund " + paymentId);
            return answer();
        }

        @Override
        public void assignProvider(ProviderAssignment body) {
            calls.add("assign " + body.bookingId() + " " + body.providerId());
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
        }

        @Override
        public PaymentList list(UUID bookingId) {
            calls.add("list " + bookingId);
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
            return new PaymentList(listed);
        }

        private Payment answer() {
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
            return new Payment(id, status, reason);
        }
    }
}
