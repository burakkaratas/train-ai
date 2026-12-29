package com.reservation.payment.application.port.in;

import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.StatusTotal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Rezervasyon ödemelerini okuma (ADR-0047). Üyelik ücreti burada görünmez (ADR-0104). */
public interface PaymentQueries {

    /** Ödeme yoksa ya da rezervasyonun değilse 404 ({@code PAY-BUS-0002}). */
    Payment get(PaymentId id);

    /** Rezervasyonun ödemeleri, açılış sırasıyla; yoksa boş. */
    List<Payment> listByBooking(UUID bookingId);

    /** Son değişikliği günde (UTC) olan sonuçlanmış rezervasyon ödemelerinin durum ve para birimi başına toplamları (ADR-0087). */
    List<StatusTotal> dailyTotals(LocalDate day);
}
