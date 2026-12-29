package com.reservation.membership.domain;

import java.util.Objects;
import java.util.UUID;

/** Bir planın kimliği: UUID v7 ({@link UuidV7}), zamana göre sıralı. */
public record PlanId(UUID value) {

    public PlanId {
        Objects.requireNonNull(value, "value");
    }

    public static PlanId newId(long epochMillis) {
        return new PlanId(UuidV7.generate(epochMillis));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
