package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/** Kaynak kimliği, UUID v7 ({@link UuidV7}). */
public record ResourceId(UUID value) {

    public ResourceId {
        Objects.requireNonNull(value, "value");
    }

    public static ResourceId newId(long epochMillis) {
        return new ResourceId(UuidV7.generate(epochMillis));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
