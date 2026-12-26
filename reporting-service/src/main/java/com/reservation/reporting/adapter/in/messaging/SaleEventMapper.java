package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.inventory.QuantitySold;
import com.reservation.events.inventory.RangeSold;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SlotsSold;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.SaleChange;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * inventory'nin satış olayından değişikliğe (ADR-0083), elle (ADR-0071). Sağlayıcı ve satılan step-14.6'da olaya
 * eklendi (varsayılanı {@code null}): onlarsız satış kapsamlanamaz ve doluluğa sayılamaz, DLT'ye gider
 * ({@code RPT-SYS-0001}).
 */
final class SaleEventMapper {

    private SaleEventMapper() {}

    /**
     * Satılamayan ({@code REJECTED}), geri alınamayan ({@code RELEASE_REJECTED}) ve tanınmayan ({@code UNKNOWN}) türde
     * {@code null}: okuma modelinde değişiklik yok. Geri alınan ({@code RELEASED}, ADR-0094) satışın satırları birim 0 ve
     * aralıksız yazılır: {@code ReplacingMergeTree} satılanı onunla değiştirir, doluluk düşer. Geri alınan birim
     * bilinmiyorsa (tekrar gelen komutun olayı) değişiklik yok: ilk olay düşmüştü.
     */
    static @Nullable SaleChange change(SaleEvent event) {
        return switch (event.getType()) {
            case SOLD -> sold(event, false);
            case RELEASED -> event.getSold() == null ? null : sold(event, true);
            case REJECTED, RELEASE_REJECTED, UNKNOWN -> null;
        };
    }

    private static SaleChange sold(SaleEvent event, boolean released) {
        String provider = event.getProviderId();
        if (provider == null) {
            throw EventBatch.missing("providerId");
        }
        UUID providerId = UUID.fromString(provider);
        UUID bookingId = UUID.fromString(event.getBookingId());
        UUID messageId = UUID.fromString(event.getEventId());
        return switch (event.getSold()) {
            case SlotsSold slots ->
                new SaleChange(
                        providerId,
                        bookingId,
                        AllocationKind.SLOT,
                        UUID.fromString(slots.getEventId()),
                        null,
                        slots.getSections().stream()
                                .map(units ->
                                        new SaleChange.SoldSection(units.getSection(), released ? 0 : units.getUnits()))
                                .toList(),
                        null,
                        null,
                        event.getOccurredAt(),
                        messageId);
            case QuantitySold quantity ->
                new SaleChange(
                        providerId,
                        bookingId,
                        AllocationKind.QUANTITY,
                        UUID.fromString(quantity.getEventId()),
                        null,
                        List.of(new SaleChange.SoldSection(
                                quantity.getSection(), released ? 0 : quantity.getQuantity())),
                        null,
                        null,
                        event.getOccurredAt(),
                        messageId);
            case RangeSold range ->
                new SaleChange(
                        providerId,
                        bookingId,
                        AllocationKind.RANGE,
                        null,
                        UUID.fromString(range.getResourceId()),
                        List.of(),
                        released ? null : range.getStart(),
                        released ? null : range.getEnd(),
                        event.getOccurredAt(),
                        messageId);
            case null -> throw EventBatch.missing("sold");
            default ->
                throw EventBatch.unreadable("sold", event.getSold().getClass().getSimpleName());
        };
    }
}
