package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Bir etkinliğin bir koltuğunun kimliği. Veritabanı üretir ({@code uuidv7()}): koltuklar etkinlik yayınlanınca tek bir
 * {@code INSERT ... SELECT} ile oluşur, Java'da tek tek kurulmaz. booking-service koltuğu bu kimlikle tanır (step-05).
 */
public record SeatId(UUID value) {

    public SeatId {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
