package com.reservation.booking.domain;

/**
 * Rezervasyonun durumu. Şimdilik ödeme bekleyen ve süresi dolan; ödenen ({@code CONFIRMED}) step-05.5'te, iptal
 * step-08'de gelir.
 */
public enum BookingStatus {
    /** Tutma inventory'de duruyor; müşteri {@code expiresAt}'a kadar öder. Tabloda yazılan tek durum. */
    PENDING_PAYMENT,
    /**
     * Ödeme gelmeden tutmanın süresi doldu. Tabloya yazılmaz, okurken hesaplanır ({@link Booking#statusAt}): süre
     * dolunca satırı değiştiren bir iş yok, olması da gerekmiyor (zamanlanmış işler step-05.6).
     */
    EXPIRED
}
