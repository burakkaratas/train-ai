package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.Sale;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SoldUnits;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.SystemException;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Parası alınan rezervasyonun satışı (ADR-0076, orkestrasyon). Satış onayı HTTP yolundakinin aynısı (ADR-0042): tutanın
 * adına, tekrarlanabilir. Tetik saga'nın CONFIRM_SALE komutu; ayırma komutta gelir.
 *
 * <p><b>Ret ile arıza ayrı.</b> İş kuralı satışı reddederse (tutma düştü, etkinlik iptal edildi, yer kalmadı) sonuç
 * {@code REJECTED} yayınlanır, saga parayı iade ettirir. Arıza (Redis, veritabanı) fırlar: komut yeniden denenir;
 * denemeler biterse DLT'ye düşer, saga süresi geçen komutu yeniden gönderir.
 *
 * <p><b>Olay satışla aynı işlemde değil</b> (ADR-0075). Satış onayı tutma türüne göre Redis'e de dokunur ve kendi
 * işlemini kendisi kurar (ADR-0033: Redis beklenirken bağlantı tutulmaz); sonucun olayı ayrı bir işlemde outbox'a
 * yazılır. Aradaki pencerede süreç ölürse satış yapılmış, olay yazılmamış olur: komut commit edilmediği için Kafka onu
 * yeniden getirir (saga da yeniden gönderir), satış onayı tekrarlanabilir (aynı tutana aynı satış), sonuç bu kez yazılır.
 *
 * <p><b>Satılan olayda</b> (ADR-0083): sağlayıcı (etkinliğin ya da kaynağın sahibi) ve satılan birim, slotlarda bölüm
 * başına. Okuma modelinin doluluğu bundan; booking'in olayı birim taşımaz.
 */
@Service
class BookingSaleService implements BookingSales {

    /** Satış onayını yapan: komutu veren saga, HTTP yolundaki {@code azp} gibi. */
    static final String SOLD_BY = "saga-service";

    private static final Logger LOG = LoggerFactory.getLogger(BookingSaleService.class);

    private final SlotHoldCommands slots;
    private final QuantityHoldCommands quantities;
    private final RangeHoldCommands ranges;
    private final EventRepository catalogEvents;
    private final ResourceRepository resources;
    private final EventSlotRepository eventSlots;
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
            SaleEvents events,
            Clock clock,
            TransactionOperations transactions) {
        this.slots = slots;
        this.quantities = quantities;
        this.ranges = ranges;
        this.catalogEvents = catalogEvents;
        this.resources = resources;
        this.eventSlots = eventSlots;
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

    private Sale confirm(BookingAllocation allocation) {
        UUID holder = allocation.holderId();
        return switch (allocation.target()) {
            case Target.Slot slot -> slots.confirm(slot.event(), allocation.holdId(), holder, SOLD_BY);
            case Target.Quantity quantity ->
                quantities.confirm(quantity.event(), quantity.section(), allocation.holdId(), holder, SOLD_BY);
            case Target.Range range -> ranges.confirm(range.resource(), allocation.holdId(), holder, SOLD_BY);
        };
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
            case SoldUnits.Range range ->
                resources
                        .findById(range.resource())
                        .orElseThrow(() -> new SystemException("INV-SYS-0003", null, range.resource()))
                        .ownerId();
        };
    }

    private ProviderId eventOwner(EventId event) {
        return catalogEvents
                .findById(event)
                .orElseThrow(() -> new SystemException("INV-SYS-0003", null, event))
                .providerId();
    }
}
