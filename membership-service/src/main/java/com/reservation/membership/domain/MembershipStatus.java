package com.reservation.membership.domain;

/**
 * Üyeliğin durumu (ADR-0101, ADR-0104, ADR-0106).
 *
 * <pre>
 * PENDING_PAYMENT ──► ACTIVE ◄──► PAST_DUE  (dönem bitti, yeni dönemin ücreti isteniyor; alınınca yeniden ACTIVE)
 *    │    │             │            │
 *    │    │             │            ├──► CANCELED  (müşteri vazgeçti)
 *    │    │             │            └──► EXPIRED   (ücret süresinde alınamadı)
 *    │    │             ├──► CANCELED               (iptal istenmişti, dönem bitti)
 *    │    │             └──► EXPIRED                (planı kapanmış, dönem bitti)
 *    │    └──► CANCELED                             (müşteri ödemeden vazgeçti)
 *    └──► EXPIRED                                   (ilk ücret süresinde alınamadı)
 * </pre>
 *
 * <p>Hesap silinince (ADR-0108) açık üyelik hangi durumda olursa olsun {@code CANCELED} olur.
 */
public enum MembershipStatus {
    /** İlk ücret bekleniyor: ödeme sürüyor ya da reddedildi, yeniden denenebilir. Avantaj yok. */
    PENDING_PAYMENT,
    /** Ücreti alındı. İptal istense de dönem sonuna kadar böyle kalır. */
    ACTIVE,
    /** Dönemi bitti, yeni dönemin ücreti alınmadı. Avantaj yok. */
    PAST_DUE,
    /** Ücreti süresinde alınamadı ya da planı kapandığı için yenilenmedi. */
    EXPIRED,
    /** Müşteri iptal etti. */
    CANCELED;

    /** Açık üyelik: müşteri aynı sağlayıcıda ikincisini açamaz. */
    public boolean isOpen() {
        return this != EXPIRED && this != CANCELED;
    }
}
