package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.CancelledEventHolds;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * İptal edilen etkinliğin Redis'teki tutmaları silinir (ADR-0043). İşlem yok: Redis beklenirken veritabanı bağlantısı
 * tutulmaz (ADR-0033); etkinlik deponun kendi kısa okumasında okunur.
 *
 * <p>Önce etkinliğin iptal edildiği denetlenir: port olaydan başka bir yerden de çağrılabilir, yayındaki etkinliğin
 * tutmaları silinmemeli. Tablodaki yedek tutmalar (Redis kapalıyken yazılanlar) kalır; süreleri dolunca okuyan
 * saymaz, temizlik işi siler.
 */
@Service
class CancelledEventHoldService implements CancelledEventHolds {

    private static final Logger LOG = LoggerFactory.getLogger(CancelledEventHoldService.class);

    private final EventRepository events;
    private final SlotHoldStore slotHolds;
    private final QuantityHoldStore quantityHolds;

    CancelledEventHoldService(EventRepository events, SlotHoldStore slotHolds, QuantityHoldStore quantityHolds) {
        this.events = events;
        this.slotHolds = slotHolds;
        this.quantityHolds = quantityHolds;
    }

    @Override
    public void release(EventId event) {
        boolean cancelled = events.findById(event)
                .map(found -> found.status() == EventStatus.CANCELLED)
                .orElse(false);
        if (!cancelled) {
            LOG.warn("Holds of event {} not released: the event is not cancelled", event.value());
            return;
        }
        slotHolds.releaseAll(event);
        quantityHolds.releaseAll(event);
    }
}
