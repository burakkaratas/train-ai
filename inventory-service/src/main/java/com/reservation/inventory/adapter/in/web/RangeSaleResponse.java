package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.RangeSale;
import java.time.Instant;
import java.util.UUID;

/**
 * Aralık satışı (ADR-0042). Tekrarlanan onay aynı gövdeyi alır.
 *
 * @param holdId satılan tutma; satışın da kimliği
 * @param from kiralamanın başlangıcı
 * @param to kiralamanın bitişi (dahil değil)
 * @param price tutma anındaki fiyat (süre × saatlik ücret)
 * @param soldBy onayı yapan servis
 */
record RangeSaleResponse(
        UUID holdId,
        UUID resourceId,
        UUID holderId,
        Instant from,
        Instant to,
        PriceResponse price,
        String soldBy,
        Instant soldAt) {

    static RangeSaleResponse from(RangeSale sale) {
        return new RangeSaleResponse(
                sale.holdId().value(),
                sale.resourceId().value(),
                sale.holderId(),
                sale.range().start(),
                sale.range().end(),
                PriceResponse.from(sale.price()),
                sale.soldBy(),
                sale.soldAt());
    }
}
