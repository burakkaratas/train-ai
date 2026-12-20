package com.reservation.booking.adapter.out.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.out.Payments.ActivePayment;
import com.reservation.booking.application.port.out.Payments.Charge;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.contract.ServiceClientContractTest;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;

/**
 * booking'in payment istemcisi ({@link HttpPayments}), payment'ın booking için yazdığı sözleşmeye karşı (ADR-0048;
 * {@code payment-service/src/contractTest/resources/contracts/booking}): ödeme, iade, rezervasyonun ödemeleri, eski ödemelerin sağlayıcısı (ADR-0057). Kimlikler
 * sözleşmedeki ({@code BookingBase}); Idempotency-Key booking'in ürettiği biçimde (UUID).
 */
@ServiceClientContractTest
@Import(HttpPayments.class)
@AutoConfigureStubRunner(ids = "com.reservation:payment-service", generateStubs = true)
@TestPropertySource(
        properties = "spring.http.serviceclient.payment.base-url="
                + "http://localhost:${stubborn.contract.stubrunner.runningstubs.payment-service.port}")
class PaymentContractTest {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID CAPTURED = id("80");

    @Autowired
    HttpPayments payments;

    @Test
    void theMoneyIsTaken() {
        assertThat(payments.charge(booking("60"), "card", key())).isEqualTo(new Charge(CAPTURED, null));
    }

    @Test
    void aDeclineCarriesItsReason() {
        assertThat(payments.charge(booking("61"), "card-insufficient", key()))
                .isEqualTo(new Charge(id("81"), "INSUFFICIENT_FUNDS"));
    }

    @Test
    void anActivePaymentIsABookingConflict() {
        assertThatThrownBy(() -> payments.charge(booking("62"), "card", key()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo("BKG-BUS-0007"));
    }

    @Test
    void anUnreachableProviderMeansNoMoneyWasTaken() {
        assertThatThrownBy(() -> payments.charge(booking("63"), "card-unavailable", key()))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo("BKG-API-0001"));
    }

    @Test
    void theMoneyIsGivenBack() {
        assertThatCode(() -> payments.refund(CAPTURED)).doesNotThrowAnyException();
    }

    @Test
    void theActivePaymentOfABookingIsFound() {
        assertThat(payments.active(new BookingId(id("60")))).contains(new ActivePayment(CAPTURED, true));
    }

    /** Eski ödemelerin sağlayıcısı (ADR-0057). */
    @Test
    void theProviderIsAssignedToTheBookingsPayments() {
        assertThatCode(() -> payments.assignProvider(new BookingId(id("60")), PROVIDER))
                .doesNotThrowAnyException();
    }

    private static Booking booking(String suffix) {
        Instant now = Instant.parse("2026-12-14T10:00:00Z");
        return new Booking(
                new BookingId(id(suffix)),
                CUSTOMER,
                PROVIDER,
                new HoldRef.Slot(id("10"), id("20")),
                Money.of(new BigDecimal("250.00"), "TRY"),
                BookingStatus.PENDING_PAYMENT,
                now.plusSeconds(600),
                now,
                null);
    }

    /** booking'in ürettiği biçim: UUID (BookingService.paymentKey). */
    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static UUID id(String suffix) {
        return UUID.fromString("019b1c3e-0000-7000-8000-0000000000" + suffix);
    }
}
