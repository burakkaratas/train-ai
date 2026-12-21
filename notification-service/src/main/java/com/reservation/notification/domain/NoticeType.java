package com.reservation.notification.domain;

/** Bildirimin konusu: rezervasyon açıldı, ödendi ve satıldı, satılamadı (para iade edildi), ödenmeden süresi doldu. */
public enum NoticeType {
    CREATED,
    CONFIRMED,
    FAILED,
    EXPIRED
}
