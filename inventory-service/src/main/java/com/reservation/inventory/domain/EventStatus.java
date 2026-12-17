package com.reservation.inventory.domain;

/**
 * Etkinliğin yaşam döngüsü.
 *
 * <pre>
 * DRAFT --publish--> PUBLISHED
 *   \                   |
 *    \---cancel---> CANCELLED <---cancel
 * </pre>
 */
public enum EventStatus {
    /** Oluşturuldu, henüz satışa açık değil. */
    DRAFT,
    /** Yayında, bilet satılabilir. */
    PUBLISHED,
    /** İptal edildi; son durum, geri dönüşü yok. */
    CANCELLED
}
