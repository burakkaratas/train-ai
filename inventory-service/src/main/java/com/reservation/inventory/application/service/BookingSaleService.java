package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.application.port.out.SaleReleases;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Sale;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SoldUnits;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.SystemException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Parası alınan rezervasyonun satışı (ADR-0076, orkestrasyon) ve iptal edilen rezervasyonun satışının geri alınması
 * (ADR-0094). Satış onayı HTTP yolundakinin aynısı (ADR-0042): tutanın adına, tekrarlanabilir. Tetik saga'nın
 * CONFIRM_SALE ve RELEASE_SALE komutları; ayırma komutta gelir.
 *
 * <p><b>Ret ile arıza ayrı.</b> İş kuralı satışı reddederse (tutma düştü, etkinlik iptal edildi, yer kalmadı) sonuç
 * {@code REJECTED} yayınlanır, saga parayı iade ettirir; geri almayı reddederse (etkinlik başlamış, satış yok)
 * {@code RELEASE_REJECTED}, rezervasyon onaylı kalır. Arıza (Redis, veritabanı) fırlar: komut yeniden denenir;
 * denemeler biterse DLT'ye düşer, saga süresi geçen komutu yeniden gönderir.
 *
 * <p><b>İade kuralı burada</b> (ADR-0094): zamanı bilen servis bu. Müşterinin iptali etkinlik ya da aralık başladıysa
 * reddedilir; sağlayıcının iptali (etkinlik iptal edildi, kaynak kapatıldı) her zaman geri alınır. Kısmi iade gelirse
 * tutar da burada hesaplanır ve yanıtla saga'ya döner.
 *
 * <p><b>Olay satışla aynı işlemde değil</b> (ADR-0075). Satış onayı tutma türüne göre Redis'e de dokunur ve kendi
 * işlemini kendisi kurar (ADR-0033: Redis beklenirken bağlantı tutulmaz); sonucun olayı ayrı bir işlemde outbox'a
 * yazılır. Aradaki pencerede süreç ölürse satış yapılmış, olay yazılmamış olur: komut commit edilmediği için Kafka onu
 * yeniden getirir (saga da yeniden gönderir), satış onayı tekrarlanabilir (aynı tutana aynı satış), sonuç bu kez yazılır.
 * Geri alma da öyle: geri alınmış satış ({@link SaleReleases}) için {@code RELEASED} yeniden yayınlanır; türe özgü iz
 * silindiği için geri alınan birim bu kez bilinmez, okuma modeli ilk olayla düşmüştü.
 *
 * <p><b>Satılan olayda</b> (ADR-0083): sağlayıcı (etkinliğin ya da kaynağın sahibi) ve satılan birim, slotlarda bölüm
 * başına. Okuma modelinin doluluğu bundan; booking'in olayı birim taşımaz. Geri alma aynı yapıyı taşır: okuma modeli ne
 * düşeceğini bilir.
 */
@Service
class BookingSaleService implements BookingSales {

    /** Satış onayını yapan: komutu veren saga, HTTP yolundaki {@code azp} gibi. */
    static final String SOLD_BY = "saga-service";

    /** Başlamış etkinliğin ya da aralığın satışı müşteri tarafından geri alınamaz. */
    static final String STARTED = "INV-BUS-0021";

    /** Geri alınacak satış yok. */
    static final String NO_SALE = "INV-BUS-0022";

    private static final Logger LOG = LoggerFactory.getLogger(BookingSaleService.class);

    private final SlotHoldCommands slots;
    private final QuantityHoldCommands quantities;
    private final RangeHoldCommands ranges;
    private final EventRepository catalogEvents;
    private final ResourceRepository resources;
    private final EventSlotRepository eventSlots;
    private final EventPoolRepository pools;
    private final ResourceOccupancy occupancy;
    private final SaleReleases releases;
    private final SaleEvents events;
    private final Clock clock;
    private final TransactionOperations transactions;

    BookingSaleService(
            SlotHoldCommands slots,
            QuantityHoldCommands quantities,
            RangeHoldCommands ranges,
            EventRepository catalogEvents,
            ResourceRepository resources,
            EventSlotRepository eventSlots,
            EventPoolRepository pools,
            ResourceOccupancy occupancy,
            SaleReleases releases,
            SaleEvents events,
            Clock clock,
            TransactionOperations transactions) {
        this.slots = slots;
        this.quantities = quantities;
        this.ranges = ranges;
        this.catalogEvents = catalogEvents;
        this.resources = resources;
        this.eventSlots = eventSlots;
        this.pools = pools;
        this.occupancy = occupancy;
        this.releases = releases;
        this.events = events;
        this.clock = clock;
        this.transactions = transactions;
    }

    @Override
    public void sell(BookingAllocation allocation, UUID paymentId) {
        UUID bookingId = allocation.bookingId();
        Sale sale;
        try {
            sale = confirm(allocation);
        } catch (BusinessException rejected) {
            LOG.atInfo()
                    .addKeyValue("event.action", "inventory.sale")
                    .addKeyValue("booking.id", bookingId)
                    .addKeyValue("error.code", rejected.code())
                    .log("Paid booking not sold, the payment is to be refunded");
            transactions.executeWithoutResult(
                    _ -> events.rejected(allocation, paymentId, rejected.code(), clock.instant()));
            return;
        }
        SoldUnits units = units(sale);
        ProviderId provider = provider(units);
        transactions.executeWithoutResult(_ -> events.sold(allocation, provider, units, paymentId, clock.instant()));
    }

    @Override
    public void release(BookingAllocation allocation, UUID paymentId, String reason) {
        Instant now = clock.instant();
        if (releases.releasedAt(allocation.holdId()).isPresent()) {
            // Tekrar gelen komut: satış çoktan geri alındı, sonuç yeniden yayınlanır.
            ProviderId provider = provider(allocation.target());
            transactions.executeWithoutResult(_ -> events.released(allocation, provider, null, paymentId, now));
            return;
        }
        Optional<Sale> found = findSale(allocation);
        if (found.isEmpty()) {
            rejectRelease(allocation, paymentId, NO_SALE, now);
            return;
        }
        Sale sale = found.get();
        if (CUSTOMER_REASON.equals(reason) && started(sale, now)) {
            rejectRelease(allocation, paymentId, STARTED, now);
            return;
        }
        SoldUnits units = units(sale);
        ProviderId provider = provider(units);
        undo(sale, now);
        LOG.atInfo()
                .addKeyValue("event.action", "inventory.sale.release")
                .addKeyValue("booking.id", allocation.bookingId())
                .addKeyValue("hold.id", allocation.holdId().value())
                .addKeyValue("booking.cancellation", reason)
                .log("Sale released, the payment is to be refunded");
        transactions.executeWithoutResult(
                _ -> events.released(allocation, provider, units, paymentId, clock.instant()));
    }

    private void rejectRelease(BookingAllocation allocation, UUID paymentId, String rejection, Instant now) {
        LOG.atInfo()
                .addKeyValue("event.action", "inventory.sale.release")
                .addKeyValue("booking.id", allocation.bookingId())
                .addKeyValue("error.code", rejection)
                .log("Sale not released, the booking stays confirmed");
        transactions.executeWithoutResult(_ -> events.releaseRejected(allocation, paymentId, rejection, now));
    }

    private Sale confirm(BookingAllocation allocation) {
        UUID holder = allocation.holderId();
        return switch (allocation.target()) {
            case Target.Slot slot -> slots.confirm(slot.event(), allocation.holdId(), holder, SOLD_BY);
            case Target.Quantity quantity ->
                quantities.confirm(quantity.event(), quantity.section(), allocation.holdId(), holder, SOLD_BY);
            case Target.Range range -> ranges.confirm(range.resource(), allocation.holdId(), holder, SOLD_BY);
        };
    }

    private Optional<Sale> findSale(BookingAllocation allocation) {
        return switch (allocation.target()) {
            case Target.Slot _ -> eventSlots.findSale(allocation.holdId()).map(sale -> sale);
            case Target.Quantity _ -> pools.findSale(allocation.holdId()).map(sale -> sale);
            case Target.Range _ -> occupancy.findSale(allocation.holdId()).map(sale -> sale);
        };
    }

    /** Etkinlik ya da aralık başladı mı: müşterinin iptali artık geri alınmaz. */
    private boolean started(Sale sale, Instant now) {
        return switch (sale) {
            case SlotSale slot -> !event(slot.eventId()).startsAt().isAfter(now);
            case QuantitySale quantity -> !event(quantity.eventId()).startsAt().isAfter(now);
            case RangeSale range -> !range.range().start().isAfter(now);
        };
    }

    private void undo(Sale sale, Instant now) {
        switch (sale) {
            case SlotSale slot -> eventSlots.releaseSale(slot, now);
            case QuantitySale quantity -> pools.releaseSale(quantity, now);
            case RangeSale range -> occupancy.releaseSale(range, now);
        }
    }

    /** Slot satışı yalnızca kimlikleri taşır; bölümleri etkinliğin slotlarından. */
    private SoldUnits units(Sale sale) {
        return switch (sale) {
            case SlotSale slot -> {
                Map<SectionCode, Integer> bySection =
                        eventSlots.findByIds(slot.eventId(), slot.slots(), clock.instant()).stream()
                                .collect(Collectors.groupingBy(EventSlot::section, Collectors.summingInt(_ -> 1)));
                if (bySection.values().stream().mapToInt(Integer::intValue).sum()
                        != slot.slots().size()) {
                    throw new SystemException("INV-SYS-0003", null, slot.holdId());
                }
                yield SoldUnits.Slots.of(slot.eventId(), bySection);
            }
            case QuantitySale quantity ->
                new SoldUnits.Quantity(quantity.eventId(), quantity.section(), quantity.quantity());
            case RangeSale range -> new SoldUnits.Range(range.resourceId(), range.range());
        };
    }

    private ProviderId provider(SoldUnits units) {
        return switch (units) {
            case SoldUnits.Slots slots -> eventOwner(slots.event());
            case SoldUnits.Quantity quantity -> eventOwner(quantity.event());
            case SoldUnits.Range range -> resourceOwner(range.resource());
        };
    }

    private ProviderId provider(Target target) {
        return switch (target) {
            case Target.Slot slot -> eventOwner(slot.event());
            case Target.Quantity quantity -> eventOwner(quantity.event());
            case Target.Range range -> resourceOwner(range.resource());
        };
    }

    private ProviderId eventOwner(EventId event) {
        return event(event).providerId();
    }

    private Event event(EventId event) {
        return catalogEvents.findById(event).orElseThrow(() -> new SystemException("INV-SYS-0003", null, event));
    }

    private ProviderId resourceOwner(ResourceId resource) {
        return resources
                .findById(resource)
                .orElseThrow(() -> new SystemException("INV-SYS-0003", null, resource))
                .ownerId();
    }
}
