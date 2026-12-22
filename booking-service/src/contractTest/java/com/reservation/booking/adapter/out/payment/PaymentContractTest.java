package com.reservation.booking.adapter.out.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.reservation.booking.application.port.out.Payments.ActivePayment;
import com.reservation.booking.domain.BookingId;
import com.reservation.platform.contract.ServiceClientContractTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;

/**
 * booking'in payment istemcisi ({@link HttpPayments}), payment'ın booking için yazdığı sözleşmeye karşı (ADR-0048;
 * {@code payment-service/src/contractTest/resources/contracts/booking}): iade ve rezervasyonun ödemeleri, süre aşımı
 * işinin emniyet ağı (ADR-0074). Parayı booking olayla ister; o sözleşme {@code contracts/booking/events}'te
 * ({@code PaymentEventsContractTest}). Kimlikler sözleşmedeki ({@code BookingBase}).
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
    void theMoneyIsGivenBack() {
        assertThatCode(() -> payments.refund(CAPTURED)).doesNotThrowAnyException();
    }

    @Test
    void theActivePaymentOfABookingIsFound() {
        assertThat(payments.active(new BookingId(id("60")))).contains(new ActivePayment(CAPTURED, true));
    }

    private static UUID id(String suffix) {
        return UUID.fromString("019b1c3e-0000-7000-8000-0000000000" + suffix);
    }
}
