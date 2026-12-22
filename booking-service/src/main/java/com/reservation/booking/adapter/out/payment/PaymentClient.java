package com.reservation.booking.adapter.out.payment;

import com.reservation.platform.client.ServiceClients;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * payment-service'in ödeme uç noktaları (ADR-0047), HTTP Interface ile (ADR-0041); step-09'dan beri yalnızca süre
 * aşımı işinin emniyet ağı (ADR-0074): parayı payment olayla alır. Adres
 * {@code spring.http.serviceclient.payment.base-url}; token, zaman aşımı ve hata çevirisi platformdan.
 */
@HttpExchange("/api/v1/payments")
@ClientRegistrationId(ServiceClients.REGISTRATION_ID)
interface PaymentClient {

    @PostExchange("/{id}/refund")
    Payment refund(@PathVariable UUID id);

    @GetExchange
    PaymentList list(@RequestParam UUID bookingId);

    /** payment'ın {@code PaymentResponse}'u; yalnızca booking'in kullandığı alanlar. */
    record Payment(UUID id, String status) {}

    /** payment'ın {@code PaymentListResponse}'u. */
    record PaymentList(List<Payment> items) {}
}
