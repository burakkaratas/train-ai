package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.ExpiredHolds;
import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * Süresi geçen tablo tutmalarının temizliği: aralık tutmaları (ADR-0037) ve Redis'e ulaşılamazken yazılan adet
 * tutmaları (ADR-0040). İkisi de doğruluk için gerekmez (okuyan ve yazan süresi geçeni saymaz), yalnızca tablolar
 * şişmesin diye. Her depo kendi {@code DELETE}'ini kendi işleminde çalıştırır.
 */
@Service
class ExpiredHoldService implements ExpiredHolds {

    private final ResourceOccupancy occupancy;
    private final EventPoolRepository pools;
    private final Clock clock;

    ExpiredHoldService(ResourceOccupancy occupancy, EventPoolRepository pools, Clock clock) {
        this.occupancy = occupancy;
        this.pools = pools;
        this.clock = clock;
    }

    @Override
    public int purge() {
        Instant now = clock.instant();
        return occupancy.purgeExpiredHolds(now) + pools.purgeExpiredHolds(now);
    }
}
