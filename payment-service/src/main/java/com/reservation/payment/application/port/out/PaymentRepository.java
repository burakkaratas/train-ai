package com.reservation.payment.application.port.out;

import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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

    /** Rezervasyonun ödemeleri, açılış sırasıyla. */
    List<Payment> findByBooking(UUID bookingId);

    /** {@code cutoff}'tan önce açılmış, hâlâ {@code PENDING} ödemeler; en eskisi önce, en çok {@code limit} tane. */
    List<Payment> findPendingCreatedBefore(Instant cutoff, int limit);

    /**
     * Rezervasyonun sağlayıcısı yazılmamış ödemelerine sağlayıcıyı yazar (ADR-0057); yazılmışlara dokunmaz.
     *
     * @return yazılan ödeme sayısı
     */
    int assignProvider(UUID bookingId, UUID providerId);
}
