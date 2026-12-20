package com.reservation.payment.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentQueries;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.contract.AbstractProducerContractBase;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.idempotency.IdempotentRequests;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * booking-service'in sözleşmeleri ({@code contracts/booking}) için payment'ın tarafı (ADR-0048): ödeme, iade ve
 * rezervasyonun ödemeleri (ADR-0047), eski ödemelerin sağlayıcısı (ADR-0057). Use case'ler sözleşmedeki rezervasyon ve ödeme kimliklerine göre yanıt verir.
 *
 * <p>Idempotency-Key tablosu ({@link IdempotentRequests}) veritabanı ister; burada işi her seferinde ilk kez yapar.
 * Anahtarın biçimi ve zorunluluğu yine platformun çözücüsünden: başlık eksik ya da bozuk olsaydı 400 dönerdi.
 */
@WebMvcTest(PaymentController.class)
abstract class BookingBase extends AbstractProducerContractBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");

    // Rezervasyonun sağlayıcısı (ADR-0057).
    static final UUID PROVIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");

    static final Instant AT = Instant.parse("2026-12-14T10:04:00Z");
    static final Money AMOUNT = Money.of(new BigDecimal("250.00"), "TRY");

    static final UUID CAPTURED_BOOKING = id("60");
    static final UUID DECLINED_BOOKING = id("61");
    static final UUID ACTIVE_BOOKING = id("62");
    static final UUID UNREACHABLE_BOOKING = id("63");

    static final PaymentId CAPTURED = new PaymentId(id("80"));
    static final PaymentId DECLINED = new PaymentId(id("81"));

    @MockitoBean
    PaymentCommands commands;

    @MockitoBean
    PaymentQueries queries;

    @MockitoBean
    IdempotentRequests idempotent;

    @Override
    protected String consumer() {
        return "booking-service";
    }

    // JUnit aynı sınıftaki birden çok @BeforeEach'in sırasını garanti etmez: hazırlık tek metotta, sırayla.
    @BeforeEach
    void stubs() {
        firstRequest();
        payments();
    }

    private void firstRequest() {
        given(idempotent.run(anyString(), any(IdempotencyKey.class), any(), eq(PaymentId.class), any()))
                .willAnswer(invocation -> new Outcome<>(
                        invocation.<Supplier<PaymentId>>getArgument(4).get(), false));
    }

    private void payments() {
        Payment captured = payment(CAPTURED, CAPTURED_BOOKING, "card", PaymentStatus.CAPTURED, null);
        Payment declined =
                payment(DECLINED, DECLINED_BOOKING, "card-insufficient", PaymentStatus.DECLINED, "INSUFFICIENT_FUNDS");
        // Tutar sözleşmede sayı (250.00); JSON'dan gelince ölçeği değişebilir: rezervasyonla eşleşir, tutarla değil.
        given(commands.pay(eq(CAPTURED_BOOKING), eq(CUSTOMER), eq(PROVIDER), any(), eq("card")))
                .willReturn(captured);
        given(commands.pay(eq(DECLINED_BOOKING), eq(CUSTOMER), eq(PROVIDER), any(), eq("card-insufficient")))
                .willReturn(declined);
        given(commands.pay(eq(ACTIVE_BOOKING), eq(CUSTOMER), eq(PROVIDER), any(), eq("card")))
                .willThrow(new BusinessException(Reason.CONFLICT, "PAY-BUS-0001", ACTIVE_BOOKING));
        given(commands.pay(eq(UNREACHABLE_BOOKING), eq(CUSTOMER), eq(PROVIDER), any(), eq("card-unavailable")))
                .willThrow(new ApiCallException("PAY-API-0001", (Throwable) null));
        given(queries.get(CAPTURED)).willReturn(captured);
        given(queries.get(DECLINED)).willReturn(declined);

        given(commands.refund(CAPTURED))
                .willReturn(payment(CAPTURED, CAPTURED_BOOKING, "card", PaymentStatus.REFUNDED, null));
        given(queries.listByBooking(CAPTURED_BOOKING)).willReturn(List.of(captured));
        given(commands.assignProvider(CAPTURED_BOOKING, PROVIDER)).willReturn(1);
    }

    private static Payment payment(
            PaymentId id, UUID booking, String method, PaymentStatus status, @Nullable String declineReason) {
        return new Payment(id, booking, CUSTOMER, PROVIDER, AMOUNT, method, status, declineReason, null, AT, AT);
    }

    private static UUID id(String suffix) {
        return UUID.fromString("019b1c3e-0000-7000-8000-0000000000" + suffix);
    }
}
