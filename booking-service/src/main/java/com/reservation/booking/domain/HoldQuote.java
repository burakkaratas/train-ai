package com.reservation.booking.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * inventory'nin bir tutma için verdiği teklif (ADR-0046): tutan, fiyat ve tutmanın düşeceği an. Rezervasyon fiyatını ve
 * bitişini bundan alır; booking fiyat hesaplamaz.
 */
public record HoldQuote(UUID holdId, UUID holderId, Money price, Instant expiresAt) {

    public HoldQuote {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
