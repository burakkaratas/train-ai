package com.reservation.booking.adapter.out.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.out.Payments.ActivePayment;
import com.reservation.booking.domain.BookingId;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** payment'a HTTP ile kalan iki çağrı: süre aşımı işinin etkin ödeme sorusu ve iadesi (ADR-0074). */
class HttpPaymentsTest {

    static final BookingId BOOKING =
            BookingId.newId(Instant.parse("2026-12-18T10:00:00Z").toEpochMilli());

    final Client client = new Client();
    final HttpPayments payments = new HttpPayments(client);

    @Test
    void aRefundGoesToThePayment() {
        UUID payment = UUID.randomUUID();

        payments.refund(payment);

        assertThat(client.calls).containsExactly("refund " + payment);
    }

    /** İadede para alınmıştı: "para alınmadı" denmez, hata olduğu gibi kalır, süre aşımı işi yeniden dener. */
    @Test
    void aRefundFailureIsPassedOn() {
        ApiCallException failure = new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("payment", 502, "PAY-API-0001", null));
        client.failure = failure;

        assertThatThrownBy(() -> payments.refund(UUID.randomUUID())).isSameAs(failure);
    }

    /** Etkin ödeme (ADR-0044): reddedilen, başarısız ve iade edilen sayılmaz; sürmekte olan alınmamış sayılır. */
    @Test
    void theActivePaymentIsFoundAmongTheBookingsPayments() {
        UUID captured = UUID.randomUUID();
        client.listed = List.of(
                new PaymentClient.Payment(UUID.randomUUID(), "DECLINED"),
                new PaymentClient.Payment(UUID.randomUUID(), "FAILED"),
                new PaymentClient.Payment(captured, "CAPTURED"));

        assertThat(payments.active(BOOKING)).contains(new ActivePayment(captured, true));
        assertThat(client.calls).containsExactly("list " + BOOKING.value());

        UUID pending = UUID.randomUUID();
        client.listed = List.of(new PaymentClient.Payment(pending, "PENDING"));
        assertThat(payments.active(BOOKING)).contains(new ActivePayment(pending, false));

        client.listed = List.of(new PaymentClient.Payment(UUID.randomUUID(), "REFUNDED"));
        assertThat(payments.active(BOOKING)).isEmpty();
    }

    @Test
    void anUnreachablePaymentIsPassedOnWhenLooking() {
        ApiCallException unreachable =
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
        client.failure = unreachable;

        assertThatThrownBy(() -> payments.active(BOOKING)).isSameAs(unreachable);
    }

    /** payment'ın yerine: çağrıları yazar, listeyi döner ya da verilen hatayı atar. */
    static class Client implements PaymentClient {

        final List<String> calls = new ArrayList<>();
        List<Payment> listed = List.of();

        @Nullable
        ApiCallException failure;

        @Override
        public Payment refund(UUID paymentId) {
            calls.add("refund " + paymentId);
            fail();
            return new Payment(paymentId, "REFUNDED");
        }

        @Override
        public PaymentList list(UUID bookingId) {
            calls.add("list " + bookingId);
            fail();
            return new PaymentList(listed);
        }

        private void fail() {
            ApiCallException thrown = failure;
            if (thrown != null) {
                throw thrown;
            }
        }
    }
}
