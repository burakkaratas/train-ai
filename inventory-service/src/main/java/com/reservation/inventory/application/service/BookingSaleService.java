package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.SaleEvents;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.platform.error.BusinessException;
import java.time.Clock;
import java.util.UUID;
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
 */
@Service
class BookingSaleService implements BookingSales {

    /** Satış onayını yapan: komutu veren saga, HTTP yolundaki {@code azp} gibi. */
    static final String SOLD_BY = "saga-service";

    private static final Logger LOG = LoggerFactory.getLogger(BookingSaleService.class);

    private final SlotHoldCommands slots;
    private final QuantityHoldCommands quantities;
    private final RangeHoldCommands ranges;
    private final SaleEvents events;
    private final Clock clock;
    private final TransactionOperations transactions;

    BookingSaleService(
            SlotHoldCommands slots,
            QuantityHoldCommands quantities,
            RangeHoldCommands ranges,
            SaleEvents events,
            Clock clock,
            TransactionOperations transactions) {
        this.slots = slots;
        this.quantities = quantities;
        this.ranges = ranges;
        this.events = events;
        this.clock = clock;
        this.transactions = transactions;
    }

    @Override
    public void sell(BookingAllocation allocation, UUID paymentId) {
        UUID bookingId = allocation.bookingId();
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
