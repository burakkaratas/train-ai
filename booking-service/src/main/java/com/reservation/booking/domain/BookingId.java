package com.reservation.booking.domain;

import java.util.Objects;
import java.util.UUID;

/** Bir rezervasyonun kimliği: UUID v7 ({@link UuidV7}), zamana göre sıralı; liste bu sırayla sayfalanır. */
public record BookingId(UUID value) {

    public BookingId {
        Objects.requireNonNull(value, "value");
    }

    public static BookingId newId(long epochMillis) {
        return new BookingId(UuidV7.generate(epochMillis));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
