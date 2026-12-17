package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/** Salon kimliği, UUID v7 ({@link UuidV7}). */
public record VenueId(UUID value) {

    public VenueId {
        Objects.requireNonNull(value, "value");
    }

    public static VenueId newId(long epochMillis) {
        return new VenueId(UuidV7.generate(epochMillis));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
