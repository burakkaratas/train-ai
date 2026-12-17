package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Bir tutmanın kimliği: koltuk tutması (ADR-0032) ya da kaynakta aralık tutması (ADR-0037). Tutmayı yapan bunu alır;
 * bırakma ve step-05'te satış bu kimlikle yapılır. booking-service rezervasyonu bu kimliğe bağlar. Aynı kullanıcının iki
 * tutması (iki sekme, iki rezervasyon) ayrı kimliklerdir.
 */
public record HoldId(UUID value) {

    public HoldId {
        Objects.requireNonNull(value, "value");
    }

    public static HoldId newId(long epochMillis) {
        return new HoldId(UuidV7.generate(epochMillis));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
