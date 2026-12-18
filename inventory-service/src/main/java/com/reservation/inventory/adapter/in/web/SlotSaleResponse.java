package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotSale;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Slot satışı (ADR-0042). Tekrarlanan onay aynı gövdeyi alır.
 *
 * @param holdId satılan tutma; satışın da kimliği
 * @param slotIds satılan slotlar, sıra ve numara sırasıyla
 * @param price slotların bölüm fiyatlarının toplamı, onay anında
 * @param soldBy onayı yapan servis
 */
record SlotSaleResponse(
        UUID holdId,
        UUID eventId,
        UUID holderId,
        List<UUID> slotIds,
        PriceResponse price,
        String soldBy,
        Instant soldAt) {

    static SlotSaleResponse from(SlotSale sale) {
        return new SlotSaleResponse(
                sale.holdId().value(),
                sale.eventId().value(),
                sale.holderId(),
                sale.slots().stream().map(SlotId::value).toList(),
                PriceResponse.from(sale.price()),
                sale.soldBy(),
                sale.soldAt());
    }
}
