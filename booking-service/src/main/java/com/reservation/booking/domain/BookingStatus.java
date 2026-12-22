package com.reservation.booking.domain;

/**
 * Rezervasyonun durumu (ADR-0046, ADR-0047, ADR-0044, ADR-0074).
 *
 * <pre>
 * PENDING_PAYMENT ──► PAYING ──► CONFIRMED   (para alındı, inventory sattı)
 *   ▲    │              │
 *   │    │              ├──► FAILED          (para alındı ama inventory satamadı: para iade edildi)
 *   │    │              └──► EXPIRED         (sonuç gelmedi, süre aşımı işi kapattı)
 *   │    └──► EXPIRED   (ödeme gelmeden tutmanın süresi doldu)
 *   └── PAYING          (ödeme reddedildi ya da sağlayıcıya ulaşılamadı: yeniden ödenebilir)
 * </pre>
 *
 * <p>step-09'dan beri ödeme olaylarla ilerler (koreografi, ADR-0074): müşterinin isteği {@code PAYING} yazar ve
 * {@code PAYMENT_REQUESTED} yayınlar; sonucu payment'ın ve inventory'nin olayları getirir.
 */
public enum BookingStatus {
    /** Tutma inventory'de duruyor; müşteri {@code expiresAt}'a kadar öder. */
    PENDING_PAYMENT,
    /**
     * Müşteri ödemeyi istedi (ADR-0074): payment parayı alacak, inventory satacak; sonuç olaylarla gelir. Bu sırada yeni
     * ödeme isteği 409 ({@code BKG-BUS-0004}).
     */
    PAYING,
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
