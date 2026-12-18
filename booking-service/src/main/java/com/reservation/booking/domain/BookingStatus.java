package com.reservation.booking.domain;

/**
 * Rezervasyonun durumu (ADR-0046, ADR-0047, ADR-0044). İptal step-08'de gelir.
 *
 * <pre>
 * PENDING_PAYMENT ──► CONFIRMED   (para alındı, inventory sattı)
 *        │
 *        ├──► FAILED    (para alındı ama inventory satamadı: para iade edildi)
 *        └──► EXPIRED   (ödeme gelmeden tutmanın süresi doldu)
 * </pre>
 */
public enum BookingStatus {
    /** Tutma inventory'de duruyor; müşteri {@code expiresAt}'a kadar öder. */
    PENDING_PAYMENT,
    /** Ödendi ve satıldı. */
    CONFIRMED,
    /** Para alındı ama tutma satılamadı (bu arada düştü, etkinlik iptal edildi, yer kalmadı); para iade edildi. */
    FAILED,
    /**
     * Ödeme gelmeden tutmanın süresi doldu. Süre aşımı işi (Quartz, ADR-0044) {@code expiresAt}'tan biraz sonra yazar;
     * o ana kadar okurken hesaplanır ({@link Booking#statusAt}).
     */
    EXPIRED
}
