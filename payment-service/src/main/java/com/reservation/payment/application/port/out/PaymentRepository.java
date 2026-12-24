package com.reservation.payment.application.port.out;

import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.StatusTotal;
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

    /**
     * Olayla istenen ödemeyi (ADR-0074) isteğin anahtarıyla yazar. Anahtar zaten varsa (istek ikinci kez geldi) ya da
     * rezervasyonun etkin bir ödemesi varsa yazmaz, {@code false} döner.
     */
    boolean insert(Payment payment, String requestKey);

    /** İsteğin anahtarıyla açılmış ödeme (ADR-0074); yoksa boş. */
    Optional<Payment> findByRequestKey(String requestKey);

    /**
     * Ödemeyi {@code next} durumuna geçirir, ancak durumu hâlâ {@code expected} ve sürümü bir önceki
     * ({@code next.version() - 1}, ADR-0082) ise; değilse {@code false}.
     */
    boolean update(Payment next, PaymentStatus expected);

    Optional<Payment> findById(PaymentId id);

    /** Rezervasyonun ödemeleri, açılış sırasıyla. */
    List<Payment> findByBooking(UUID bookingId);

    /** {@code cutoff}'tan önce açılmış, hâlâ {@code PENDING} ödemeler; en eskisi önce, en çok {@code limit} tane. */
    List<Payment> findPendingCreatedBefore(Instant cutoff, int limit);

    /**
     * Son değişikliği {@code [from, to)} aralığında olan, sonuçlanmış (bekleyen değil) ödemelerin durum ve para birimi
     * başına sayısı ve tutar toplamı (ADR-0087). Okuma modeli ödemenin son sonucunu olayın anıyla tutar; yayın anı
     * {@code updated_at} (PaymentService), iki taraf aynı günü görür.
     */
    List<StatusTotal> totalsSettledBetween(Instant from, Instant to);
}
