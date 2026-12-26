package com.reservation.notification.domain;

/**
 * Bildirimin konusu: rezervasyon açıldı, ödendi ve satıldı, satılamadı (para iade edildi), ödenmeden süresi doldu; iptal
 * edildi (satış geri alındı, para iade edildi) ya da iptali reddedildi (etkinlik ya da aralık başlamış; ADR-0094).
 */
public enum NoticeType {
    CREATED,
    CONFIRMED,
    FAILED,
    EXPIRED,
    CANCELLED,
    CANCEL_REJECTED
}
