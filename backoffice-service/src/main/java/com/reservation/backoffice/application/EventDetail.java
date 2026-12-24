package com.reservation.backoffice.application;

import java.time.Instant;
import java.util.UUID;

/** Etkinliğin sahibindeki durumu; {@code version} komutun If-Match'i. */
public record EventDetail(
        UUID id, UUID providerId, String name, Instant startsAt, Instant endsAt, String status, long version) {

    /** Yalnızca taslak yayınlanır (inventory'nin kuralı; ekran düğmeyi buna göre açar, karar yine sahipte). */
    public boolean publishable() {
        return "DRAFT".equals(status);
    }

    /** İptal edilmiş ya da geçmiş etkinlik yeniden iptal edilmez. */
    public boolean cancellable() {
        return !"CANCELLED".equals(status);
    }
}
