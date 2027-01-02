package com.reservation.membership.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Çıkış portu: hesap silme istekleri (ADR-0108). */
public interface AccountDeletionRepository {

    /**
     * Müşteriyi işlem bitene kadar kilitler: üye olma ile silme isteği sırayla işlenir. Yoksa isteği görmeden açılan üyelik,
     * silinmiş hesapta açık kalırdı.
     */
    void lock(UUID customerId);

    /** İsteği yazar; daha önce istenmişse dokunmaz. */
    void request(UUID customerId, Instant now);

    boolean isRequested(UUID customerId);

    /** Vakti gelmiş, bitmemiş istekler; en eskisi önce. */
    List<UUID> findDue(Instant now, int limit);

    void postpone(UUID customerId, Instant nextAttemptAt);

    void complete(UUID customerId, Instant now);
}
