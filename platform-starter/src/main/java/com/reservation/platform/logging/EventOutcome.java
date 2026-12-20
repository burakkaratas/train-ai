package com.reservation.platform.logging;

import java.util.Locale;

/** ECS {@code event.outcome}: olayı üreten tarafın gözüyle sonuç (ADR-0060). */
public enum EventOutcome {
    SUCCESS,
    FAILURE,
    UNKNOWN;

    /** ECS'nin küçük harfli değeri. */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
