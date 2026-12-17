package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Etkinlik kimliği. Çıplak bir {@code UUID} yerine ayrı bir tip: derleyici, bir etkinlik kimliğinin yanlışlıkla bir
 * rezervasyon kimliği yerine verilmesini engeller ("primitive obsession"dan kaçınmak).
 */
public record EventId(UUID value) {

    public EventId {
        Objects.requireNonNull(value, "value");
    }

    /** Yeni, zaman sıralı bir kimlik üretir (UUID v7, bkz. {@link UuidV7}). */
    public static EventId newId(long epochMillis) {
        return new EventId(UuidV7.generate(epochMillis));
    }

    public static EventId parse(String value) {
        return new EventId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
