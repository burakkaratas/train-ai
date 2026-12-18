package com.reservation.payment.application.port.out;

import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import java.util.Optional;

/** Ödemelerin deposu (ADR-0047). */
public interface PaymentRepository {

    /**
     * Yeni ödemeyi yazar. Rezervasyonun etkin bir ödemesi varsa yazmaz ve {@code false} döner (tablodaki kısmi tekil
     * indeks: aynı anda gelen iki ödemeden biri yazılır).
     */
    boolean insert(Payment payment);

    /** Ödemeyi {@code next} durumuna geçirir, ancak durumu hâlâ {@code expected} ise; değilse {@code false}. */
    boolean update(Payment next, PaymentStatus expected);

    Optional<Payment> findById(PaymentId id);
}
