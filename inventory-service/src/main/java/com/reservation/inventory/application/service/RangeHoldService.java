package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Doğrudan aralık tutması (ADR-0037): kaynağın kendisi, bir zaman aralığı için. Kural etkinliklerle aynı tabloda ve aynı
 * kısıtta ({@link ResourceOccupancy}): tutma ile etkinlik de, iki tutma da kesişmez.
 *
 * <p><b>Neden Redis değil?</b> Slot tutması Redis'te (ADR-0032), çünkü 500 kişi aynı slota basar ve kural tek bir
 * anahtara bakar. Aralıkta kural "kesişen başka aralık var mı?": Redis'te sıralı küme ve Lua ile kurulabilirdi, ama
 * etkinlikler tabloda; iki yerde aynı kural senkron tutulmalıydı. Yük testi tablonun yettiğini gösterirse Redis
 * gerekmez (ADR-0034).
 *
 * <p>İşlem yalnızca yazmanın çevresinde: açık tutma kotası Redis'te (ADR-0105), Redis beklenirken veritabanı bağlantısı
 * tutulmaz (ADR-0033).
 */
@Service
@EnableConfigurationProperties(HoldProperties.class)
class RangeHoldService implements RangeHoldCommands {

    private final ResourceRepository resources;
    private final ResourceOccupancy occupancy;
    private final Clock clock;
    private final Duration ttl;
    private final HoldMetrics metrics;
    private final MemberHolds members;
    private final TransactionOperations transactions;

    RangeHoldService(
            ResourceRepository resources,
            ResourceOccupancy occupancy,
            Clock clock,
            HoldProperties properties,
            HoldMetrics metrics,
            MemberHolds members,
            TransactionOperations transactions) {
        this.resources = resources;
        this.occupancy = occupancy;
        this.clock = clock;
        this.ttl = properties.ttl();
        this.metrics = metrics;
        this.members = members;
        this.transactions = transactions;
    }

    /**
     * Sıra: kaynak (404), kurallar (409, 400), sonra veritabanı. Kısıt kesişmeyi söyler; "önce bak, sonra yaz" yok.
     */
    @Override
    public RangeHold hold(ResourceId resourceId, TimeRange range, Requester requester) {
        Instant now = clock.instant();
        Resource resource = ResourceService.find(resources, resourceId);
        resource.requireOpen();
        MemberBenefits benefits = members.benefits(requester.userId(), resource.ownerId(), now);
        RangeHold hold =
                RangeHold.place(HoldId.newId(now.toEpochMilli()), resource, requester, range, benefits, now, ttl);
        TimeRange occupied = hold.occupancyOn(resource);
        RangeHold placed =
                members.counted(hold.holderId(), resource.ownerId(), hold.id(), benefits, hold.expiresAt(), () -> {
                    if (!Boolean.TRUE.equals(transactions.execute(_ -> occupancy.hold(hold, occupied, now)))) {
                        throw new BusinessException(Reason.CONFLICT, "INV-BUS-0013", occupied.start(), occupied.end());
                    }
                    return hold;
                });
        metrics.created(HoldMetrics.Kind.RANGE);
        return placed;
    }

    @Override
    public void release(ResourceId resourceId, HoldId id, Requester requester) {
        Instant now = clock.instant();
        Resource resource = ResourceService.find(resources, resourceId);
        RangeHold hold = occupancy
                .findHold(resourceId, id, now)
                // Başkasının tutması da "yok": var olduğunu bile öğrenmez (slot tutmasıyla aynı).
                .filter(found -> found.isReleasableBy(requester))
                .orElseThrow(() -> notFound(id));
        transactions.executeWithoutResult(_ -> occupancy.releaseHold(hold.id()));
        members.release(hold.holderId(), resource.ownerId(), id);
        metrics.released(HoldMetrics.Kind.RANGE);
    }

    /**
     * Sıra (ADR-0042): önce satış (tekrarlanan onay), sonra kaynak, tutma, tutan. Redis yok: tutma ve satış aynı
     * tabloda, tek işlemde. Tutmanın süresi denetimden sonra dolduysa depo yazmaz; o da "tutma yok" (404).
     */
    @Override
    public RangeSale confirm(ResourceId resourceId, HoldId id, UUID holderId, String soldBy) {
        Optional<RangeSale> sold = occupancy.findSale(id);
        if (sold.isPresent()) {
            return soldTo(sold.get(), resourceId, holderId);
        }
        Instant now = clock.instant();
        Resource resource = ResourceService.find(resources, resourceId);
        Optional<RangeHold> found = occupancy.findHold(resourceId, id, now);
        if (found.isEmpty()) {
            // Bu arada aynı tutmanın başka bir onayı satmış olabilir: satılan tutmanın süresi yok, artık bulunmaz.
            return soldTo(occupancy.findSale(id).orElseThrow(() -> notFound(id)), resourceId, holderId);
        }
        RangeHold hold = found.filter(held -> held.holderId().equals(holderId)).orElseThrow(() -> notFound(id));
        SaleOutcome outcome =
                Objects.requireNonNull(transactions.execute(_ -> occupancy.sell(RangeSale.of(hold, soldBy, now), now)));
        switch (outcome) {
            case SOLD -> {
                members.release(holderId, resource.ownerId(), id);
                metrics.confirmed(HoldMetrics.Kind.RANGE);
            }
            case ALREADY_SOLD -> {
                // Aynı tutmanın başka bir onayı önce bitti; satışı aşağıda okunur.
            }
            case LOST -> throw notFound(id);
        }
        return soldTo(occupancy.findSale(id).orElseThrow(() -> notFound(id)), resourceId, holderId);
    }

    /**
     * Onaydaki sıra, yazmadan (ADR-0046): kaynak, tutma, tutan. Fiyat tutmada; müşteri o fiyatı gördü. Sağlayıcı
     * kaynağın sahibi (ADR-0057): doğrudan kiralamada satan odur.
     */
    @Override
    public HoldQuote quote(ResourceId resourceId, HoldId id, UUID holderId) {
        Instant now = clock.instant();
        Resource resource = ResourceService.find(resources, resourceId);
        RangeHold hold = occupancy
                .findHold(resourceId, id, now)
                .filter(found -> found.holderId().equals(holderId))
                .orElseThrow(() -> notFound(id));
        return new HoldQuote(
                hold.id(),
                hold.holderId(),
                resource.ownerId(),
                hold.price(),
                hold.expiresAt(),
                new HeldItems.Range(hold.range()));
    }

    /** Satış bu kaynağın ve bu müşterinin değilse "yok": başkasının satışı sızmaz. */
    private static RangeSale soldTo(RangeSale sale, ResourceId resourceId, UUID holderId) {
        if (!sale.resourceId().equals(resourceId) || !sale.holderId().equals(holderId)) {
            throw notFound(sale.holdId());
        }
        return sale;
    }

    private static BusinessException notFound(HoldId id) {
        return new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", id.value());
    }
}
