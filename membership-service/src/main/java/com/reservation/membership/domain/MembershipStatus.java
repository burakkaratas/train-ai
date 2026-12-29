package com.reservation.membership.domain;

/**
 * Üyeliğin durumu (ADR-0101, ADR-0104).
 *
 * <pre>
 * PENDING_PAYMENT ──► ACTIVE ──► PAST_DUE   (dönem bitti, yeni dönemin ücreti alınmadı)
 *    │    │             │           │
 *    │    │             │           └──► CANCELED
 *    │    │             └──► CANCELED       (iptal istenmişti, dönem bitti)
 *    │    └──► CANCELED                     (müşteri ödemeden vazgeçti)
 *    └──► EXPIRED                           (ilk ücret süresinde alınamadı)
 * </pre>
 */
public enum MembershipStatus {
    /** İlk ücret bekleniyor: ödeme sürüyor ya da reddedildi, yeniden denenebilir. Avantaj yok. */
    PENDING_PAYMENT,
    /** Ücreti alındı. İptal istense de dönem sonuna kadar böyle kalır. */
    ACTIVE,
    /** Dönemi bitti, yeni dönemin ücreti alınmadı. Avantaj yok. */
    PAST_DUE,
    /** İlk ücreti süresinde alınamadı. */
    EXPIRED,
    /** Müşteri iptal etti. */
    CANCELED;

    /** Açık üyelik: müşteri aynı sağlayıcıda ikincisini açamaz. */
    public boolean isOpen() {
        return this != EXPIRED && this != CANCELED;
    }
}
