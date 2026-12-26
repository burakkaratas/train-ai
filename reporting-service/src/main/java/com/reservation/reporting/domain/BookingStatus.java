package com.reservation.reporting.domain;

/**
 * Rezervasyonun okuma modelindeki son durumu. booking-service'in durumlarının aynısı (ADR-0074, ADR-0094); okuma modeli
 * onları olaylardan kurar (step-14.5). İptalin reddi ({@code CANCEL_REJECTED}) onayı yeniden yazar.
 */
public enum BookingStatus {
    PENDING_PAYMENT,
    PAYING,
    CONFIRMED,
    FAILED,
    EXPIRED,
    /** İptal istendi (ADR-0094): satış geri alınıyor, para iade ediliyor. */
    CANCELLING,
    /** İptal edildi: para iade edildi. */
    CANCELLED
}
