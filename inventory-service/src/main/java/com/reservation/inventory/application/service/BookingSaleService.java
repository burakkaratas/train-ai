package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.BookingAllocations;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.SystemException;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Parası alınan rezervasyonun satışı (ADR-0074, koreografi). Satış onayı HTTP yolundakinin aynısı (ADR-0042): tutanın
 * adına, tekrarlanabilir. Tek fark tetik: booking'in isteği değil, payment'ın "para alındı" olayı.
 *
 * <p><b>Ret ile arıza ayrı.</b> İş kuralı satışı reddederse (tutma düştü, etkinlik iptal edildi, yer kalmadı) sonuç
 * {@code REJECTED} yayınlanır, para iade edilir. Arıza (Redis, veritabanı, ayırma henüz bilinmiyor) fırlar: olay
 * yeniden denenir; denemeler biterse DLT'ye düşer, booking'in süre aşımı işi satışı HTTP ile yapar.
 *
 * <p><b>Olay satışla aynı işlemde değil</b> (ADR-0075). Satış onayı tutma türüne göre Redis'e de dokunur ve kendi
 * işlemini kendisi kurar (ADR-0033: Redis beklenirken bağlantı tutulmaz); sonucun olayı ayrı bir işlemde outbox'a
 * yazılır. Aradaki pencerede süreç ölürse satış yapılmış, olay yazılmamış olur: tetik olayı commit edilmediği için
 * Kafka onu yeniden getirir, satış onayı tekrarlanabilir (aynı tutana aynı satış), sonuç bu kez yazılır.
 */
@Service
class BookingSaleService implements BookingSales {

    /**
     * Satış onayını yapan: satış booking'in rezervasyonu için, HTTP yolundaki {@code azp} ile aynı değer. Satış tablosu
     * iki yolu ayırmaz; tetiği ({@code payment.events}) log ve iz söyler.
     */
    static final String SOLD_BY = "booking-service";

    private static final Logger LOG = LoggerFactory.getLogger(BookingSaleService.class);

    private final BookingAllocations allocations;
    private final SlotHoldCommands slots;
    private final QuantityHoldCommands quantities;
    private final RangeHoldCommands ranges;
    private final SaleEvents events;
    private final Clock clock;
    private final TransactionOperations transactions;

    BookingSaleService(
            BookingAllocations allocations,
            SlotHoldCommands slots,
            QuantityHoldCommands quantities,
            RangeHoldCommands ranges,
            SaleEvents events,
            Clock clock,
            TransactionOperations transactions) {
        this.allocations = allocations;
        this.slots = slots;
        this.quantities = quantities;
        this.ranges = ranges;
        this.events = events;
        this.clock = clock;
        this.transactions = transactions;
    }

    @Override
    public void allocated(BookingAllocation allocation) {
        allocations.save(allocation);
    }

    @Override
    public void paid(UUID bookingId, UUID paymentId) {
        BookingAllocation allocation = allocations.find(bookingId).orElseThrow(() -> {
            LOG.atWarn()
                    .addKeyValue("event.action", "inventory.sale")
                    .addKeyValue("booking.id", bookingId)
                    .log("Paid booking has no known allocation, retried");
            return new SystemException("INV-SYS-0002", null, bookingId);
        });
        try {
            confirm(allocation);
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
        transactions.executeWithoutResult(_ -> events.sold(allocation, paymentId, clock.instant()));
    }

    private void confirm(BookingAllocation allocation) {
        UUID holder = allocation.holderId();
        switch (allocation.target()) {
            case Target.Slot slot -> slots.confirm(slot.event(), allocation.holdId(), holder, SOLD_BY);
            case Target.Quantity quantity ->
                quantities.confirm(quantity.event(), quantity.section(), allocation.holdId(), holder, SOLD_BY);
            case Target.Range range -> ranges.confirm(range.resource(), allocation.holdId(), holder, SOLD_BY);
        }
    }
}
