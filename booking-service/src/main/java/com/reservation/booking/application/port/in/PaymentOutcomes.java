package com.reservation.booking.application.port.in;

import com.reservation.booking.domain.BookingId;
import java.util.UUID;

/**
 * Giriş portu: ödemenin olaylarla gelen sonucu (ADR-0074, koreografi). payment'ın ve inventory'nin olaylarını dinleyen
 * adapter çağırır. Her biri tekrarlanabilir: yalnızca sonucu bekleyen ({@code PAYING}) rezervasyon değişir; olay ikinci
 * kez gelirse, rezervasyon bu arada kapandıysa (süre aşımı işi) ya da bu serviste yoksa bir şey yapılmaz.
 */
public interface PaymentOutcomes {

    /**
     * Para alınamadı: sağlayıcı reddetti ya da ona ulaşılamadı. Rezervasyon yeniden ödeme bekler; müşteri nedeni görür.
     *
     * @param reason sağlayıcının ret nedeni ya da {@code provider-unreachable}
     */
    void paymentFailed(BookingId id, String reason);

    /** inventory tutmayı sattı: rezervasyon {@code CONFIRMED}, ödemesiyle. */
    void sold(BookingId id, UUID paymentId);

    /** Para alındı ama satılamadı, payment iade etti: rezervasyon {@code FAILED}, ödemesiyle. */
    void refunded(BookingId id, UUID paymentId);
}
