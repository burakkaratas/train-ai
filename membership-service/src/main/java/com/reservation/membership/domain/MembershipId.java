package com.reservation.membership.domain;

import java.util.Objects;
import java.util.UUID;

/** Bir üyeliğin kimliği: UUID v7 ({@link UuidV7}), zamana göre sıralı. */
public record MembershipId(UUID value) {

    public MembershipId {
        Objects.requireNonNull(value, "value");
    }

    public static MembershipId newId(long epochMillis) {
        return new MembershipId(UuidV7.generate(epochMillis));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
