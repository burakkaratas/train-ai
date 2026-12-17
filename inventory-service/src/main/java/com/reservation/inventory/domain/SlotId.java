package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Bir etkinliğin bir slotunun kimliği. Veritabanı üretir ({@code uuidv7()}): slotlar etkinlik yayınlanınca tek bir
 * {@code INSERT ... SELECT} ile oluşur, Java'da tek tek kurulmaz. booking-service slotu bu kimlikle tanır (step-05).
 */
public record SlotId(UUID value) {

    public SlotId {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
