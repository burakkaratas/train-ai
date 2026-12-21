package com.reservation.booking.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * inventory'nin bir tutma için verdiği teklif (ADR-0046): tutan, satan sağlayıcı, fiyat ve tutmanın düşeceği an.
 * Rezervasyon fiyatını, bitişini ve sağlayıcısını (ADR-0057) bundan alır; booking fiyat hesaplamaz, sağlayıcıyı
 * kendisi bulmaz.
 *
 * @param providerId satan sağlayıcı; inventory step-05.15'ten beri her teklifte verir (step-08.2'de zorunlu)
 */
public record HoldQuote(UUID holdId, UUID holderId, UUID providerId, Money price, Instant expiresAt) {

    public HoldQuote {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
