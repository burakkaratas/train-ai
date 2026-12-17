package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.ExpiredHolds;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doğrudan aralık tutması (ADR-0037): kaynağın kendisi, bir zaman aralığı için. Kural etkinliklerle aynı tabloda ve aynı
 * kısıtta ({@link ResourceOccupancy}): tutma ile etkinlik de, iki tutma da kesişmez.
 *
 * <p><b>Neden Redis değil?</b> Koltuk tutması Redis'te (ADR-0032), çünkü 500 kişi aynı koltuğa basar ve kural tek bir
 * anahtara bakar. Aralıkta kural "kesişen başka aralık var mı?": Redis'te sıralı küme ve Lua ile kurulabilirdi, ama
 * etkinlikler tabloda; iki yerde aynı kural senkron tutulmalıydı. Yük testi tablonun yettiğini gösterirse Redis
 * gerekmez (ADR-0034).
 */
@Service
@Transactional
@EnableConfigurationProperties(HoldProperties.class)
class RangeHoldService implements RangeHoldCommands, ExpiredHolds {

    private final ResourceRepository resources;
    private final ResourceOccupancy occupancy;
    private final Clock clock;
    private final Duration ttl;

    RangeHoldService(
            ResourceRepository resources, ResourceOccupancy occupancy, Clock clock, HoldProperties properties) {
        this.resources = resources;
        this.occupancy = occupancy;
        this.clock = clock;
        this.ttl = properties.ttl();
    }

    /**
     * Sıra: kaynak (404), kurallar (409, 400), sonra veritabanı. Kısıt kesişmeyi söyler; "önce bak, sonra yaz" yok.
     */
    @Override
    public RangeHold hold(ResourceId resourceId, TimeRange range, Requester requester) {
        Instant now = clock.instant();
        Resource resource = ResourceService.find(resources, resourceId);
        RangeHold hold = RangeHold.place(HoldId.newId(now.toEpochMilli()), resource, requester, range, now, ttl);
        TimeRange occupied = hold.occupancyOn(resource);
        if (!occupancy.hold(hold, occupied, now)) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0013", occupied.start(), occupied.end());
        }
        return hold;
    }

    @Override
    public void release(ResourceId resourceId, HoldId id, Requester requester) {
        Instant now = clock.instant();
        ResourceService.find(resources, resourceId);
        RangeHold hold = occupancy
                .findHold(resourceId, id, now)
                // Başkasının tutması da "yok": var olduğunu bile öğrenmez (koltuk tutmasıyla aynı).
                .filter(found -> found.isReleasableBy(requester))
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", id.value()));
        occupancy.releaseHold(hold.id());
    }

    /** Tek bir {@code DELETE}; depo onu kendi işleminde çalıştırır. */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int purge() {
        return occupancy.purgeExpiredHolds(clock.instant());
    }
}
