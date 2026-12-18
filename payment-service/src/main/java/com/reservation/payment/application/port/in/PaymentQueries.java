package com.reservation.payment.application.port.in;

import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import java.util.List;
import java.util.UUID;

/** Ödeme okuma (ADR-0047). */
public interface PaymentQueries {

    /** Ödeme yoksa 404 ({@code PAY-BUS-0002}). */
    Payment get(PaymentId id);

    /** Rezervasyonun ödemeleri, açılış sırasıyla; yoksa boş. */
    List<Payment> listByBooking(UUID bookingId);
}
