package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.HoldId;
import java.time.Instant;
import java.util.Optional;

/**
 * Çıkış portu: satışın geri alınıp alınmadığı (ADR-0094). Geri alınan satışın türe özgü izi (slotlar, havuz, aralık)
 * silinmiş olabilir; satış satırı kalır ve geri alındığı anı taşır. Tekrar gelen geri alma komutu bununla ayıklanır.
 */
public interface SaleReleases {

    /** Bu tutmanın satışı geri alındıysa geri alındığı an; satış yoksa ya da duruyorsa boş. */
    Optional<Instant> releasedAt(HoldId id);
}
