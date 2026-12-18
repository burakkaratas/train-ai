package com.reservation.payment.adapter.in.web;

import com.reservation.payment.domain.Payment;
import java.util.List;

/**
 * Bir rezervasyonun ödemeleri (ADR-0044), açılış sırasıyla. Etkin olan ({@code PENDING} ya da {@code CAPTURED}) en çok
 * birdir.
 */
record PaymentListResponse(List<PaymentResponse> items) {

    static PaymentListResponse from(List<Payment> payments) {
        return new PaymentListResponse(
                payments.stream().map(PaymentResponse::from).toList());
    }
}
