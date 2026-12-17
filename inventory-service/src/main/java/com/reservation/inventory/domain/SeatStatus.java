package com.reservation.inventory.domain;

/**
 * Bir etkinlik koltuğunun durumu.
 *
 * <p>{@code AVAILABLE} ve {@code SOLD} kalıcıdır, tabloda yazılı. {@code HELD} yazılmaz, okunurken hesaplanır
 * (ADR-0032): koltuğun Redis'te ya da (Redis kapalıyken) tabloda süresi dolmamış bir tutması varsa. Süre dolunca
 * koltuk kimse bir şey yapmadan yeniden {@code AVAILABLE} görünür. Satış step-05'te.
 */
public enum SeatStatus {
    AVAILABLE,
    HELD,
    SOLD
}
