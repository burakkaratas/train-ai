package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.ProviderId;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Üyeliklerin yerel kopyası (ADR-0105). */
public interface MembershipRepository {

    /** Müşterinin bu sağlayıcıda {@code now} anında süresi dolmamış üyeliği. */
    Optional<Membership> findValid(UUID customer, ProviderId provider, Instant now);

    /** Yeni üyeliği ekler, var olanı yalnızca sürüm daha yeniyse günceller. Yazıldıysa {@code true}. */
    boolean saveIfNewer(Membership membership);

    /** Üyeliği kopyadan siler; yoksa bir şey olmaz. */
    void delete(UUID membership);
}
