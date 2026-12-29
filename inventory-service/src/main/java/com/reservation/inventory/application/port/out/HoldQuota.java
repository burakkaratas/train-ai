package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ProviderId;
import java.time.Instant;
import java.util.UUID;

/** Müşterinin bir sağlayıcıdaki açık tutmalarının sayısı, üç ayırma türü birlikte (ADR-0105). */
public interface HoldQuota {

    /** Tutmaya yer ayırır; sayım ve yazma tek adımda. Yer {@code expiresAt}'te kendiliğinden geri gelir. */
    Reservation reserve(UUID customer, ProviderId provider, HoldId hold, int limit, Instant expiresAt);

    /** Yeri geri verir; ayrılmamışsa bir şey yapmaz. */
    void release(UUID customer, ProviderId provider, HoldId hold);

    enum Reservation {
        RESERVED,
        EXCEEDED,
        /** Sayaca ulaşılamadı. */
        UNAVAILABLE
    }
}
