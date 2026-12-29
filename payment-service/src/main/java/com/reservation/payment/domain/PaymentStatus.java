package com.reservation.payment.domain;

/**
 * Bir ödemenin durumu (ADR-0047).
 *
 * <pre>
 * PENDING ──► CAPTURED ──► REFUNDED
 *    │
 *    ├──► DECLINED   (sağlayıcı reddetti: kart, bakiye)
 *    └──► FAILED     (sağlayıcıya ulaşılamadı; para alınmadı, yeniden denenebilir)
 * </pre>
 */
public enum PaymentStatus {
    /** Sağlayıcıya gidildi, yanıt bekleniyor. */
    PENDING,
    /** Para alındı. */
    CAPTURED,
    /** Sağlayıcı reddetti; neden {@link Payment#declineReason()}'da. */
    DECLINED,
    /** Sağlayıcıya ulaşılamadı. */
    FAILED,
    /** Alınan para geri verildi. */
    REFUNDED;

    /** Konunun (rezervasyon, üyelik dönemi) bu durumda bir ödemesi varsa yeni ödeme açılmaz: para iki kez alınmasın. */
    public boolean isActive() {
        return this == PENDING || this == CAPTURED;
    }
}
