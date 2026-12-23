package com.reservation.reporting.domain;

/**
 * Rezervasyonun okuma modelindeki son durumu. booking-service'in durumlarının aynısı (ADR-0074); okuma modeli onları
 * olaylardan kurar (step-14.5).
 */
public enum BookingStatus {
    PENDING_PAYMENT,
    PAYING,
    CONFIRMED,
    FAILED,
    EXPIRED
}
