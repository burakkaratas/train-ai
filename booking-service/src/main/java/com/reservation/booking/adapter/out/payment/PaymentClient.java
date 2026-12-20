package com.reservation.booking.adapter.out.payment;

import com.reservation.platform.client.ServiceClients;
import com.reservation.platform.idempotency.IdempotencyKey;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * payment-service'in ödeme uç noktaları (ADR-0047), HTTP Interface ile (ADR-0041). Adres
 * {@code spring.http.serviceclient.payment.base-url}; token, zaman aşımı ve hata çevirisi platformdan.
 */
@HttpExchange("/api/v1/payments")
@ClientRegistrationId(ServiceClients.REGISTRATION_ID)
interface PaymentClient {

    @PostExchange
    Payment create(@RequestHeader(IdempotencyKey.HEADER) String idempotencyKey, @RequestBody NewPayment body);

    @PostExchange("/{id}/refund")
    Payment refund(@PathVariable UUID id);

    @GetExchange
    PaymentList list(@RequestParam UUID bookingId);

    /** Eski ödemelerin sağlayıcısı (ADR-0057): yalnızca boş olanlara yazılır. */
    @PostExchange("/provider-assignments")
    void assignProvider(@RequestBody ProviderAssignment body);

    /**
     * payment'ın {@code CreatePaymentRequest}'i.
     *
     * @param providerId rezervasyonun sağlayıcısı (ADR-0057); step-05.15'ten önce açılmış rezervasyonda boş
     */
    record NewPayment(
            UUID bookingId, UUID customerId, @Nullable UUID providerId, Amount amount, String method) {}

    /** payment'ın {@code ProviderAssignmentRequest}'i. */
    record ProviderAssignment(UUID bookingId, UUID providerId) {}

    record Amount(BigDecimal amount, String currency) {}

    /** payment'ın {@code PaymentResponse}'u; yalnızca booking'in kullandığı alanlar. */
    record Payment(UUID id, String status, @Nullable String declineReason) {}

    /** payment'ın {@code PaymentListResponse}'u. */
    record PaymentList(List<Payment> items) {}
}
