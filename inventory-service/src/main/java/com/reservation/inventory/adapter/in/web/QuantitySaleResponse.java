package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.QuantitySale;
import java.time.Instant;
import java.util.UUID;

/**
 * Adet satışı (ADR-0042). Tekrarlanan onay aynı gövdeyi alır.
 *
 * @param holdId satılan tutma; satışın da kimliği
 * @param price bölüm fiyatı × adet, onay anında
 * @param soldBy onayı yapan servis
 */
record QuantitySaleResponse(
        UUID holdId,
        UUID eventId,
        String section,
        UUID holderId,
        int quantity,
        PriceResponse price,
        String soldBy,
        Instant soldAt) {

    static QuantitySaleResponse from(QuantitySale sale) {
        return new QuantitySaleResponse(
                sale.holdId().value(),
                sale.eventId().value(),
                sale.section().value(),
                sale.holderId(),
                sale.quantity(),
                PriceResponse.from(sale.price()),
                sale.soldBy(),
                sale.soldAt());
    }
}
