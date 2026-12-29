package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Slot satışı: tutmanın slotları {@code SOLD} olur. Fiyat, her slotun bölüm fiyatının toplamıdır.
 *
 * @param slots satılan slotlar
 */
public record SlotSale(
        HoldId holdId, EventId eventId, UUID holderId, List<SlotId> slots, Money price, String soldBy, Instant soldAt)
        implements Sale {

    public SlotSale {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(soldBy, "soldBy");
        Objects.requireNonNull(soldAt, "soldAt");
        slots = List.copyOf(slots);
    }

    /**
     * Tutmanın satışı. {@code found}, tutmanın slotlarının tablodaki hâlidir (bölümlerini fiyat için verir).
     * Etkinlikte olmayan slot tutmaya giremez (tutma bunu denetler), burada bulunamazsa {@code INV-VAL-0023}.
     */
    public static SlotSale of(SlotHold hold, Event event, List<EventSlot> found, String soldBy, Instant now) {
        return new SlotSale(
                hold.id(),
                hold.eventId(),
                hold.holderId(),
                hold.slots(),
                priceOf(hold, event, found),
                soldBy,
                now.truncatedTo(ChronoUnit.MICROS));
    }

    /**
     * Tutmanın fiyatı: tutma anında sabitlenen tutar (ADR-0105), yoksa slotların bölüm fiyatlarının toplamı. Satış da
     * teklif de (ADR-0046) bununla hesaplar.
     * {@code found} tutmanın slotlarının tablodaki hâli; birinin eksikliği {@code INV-VAL-0023}.
     */
    public static Money priceOf(SlotHold hold, Event event, List<EventSlot> found) {
        Money fixed = hold.price();
        if (fixed != null) {
            return fixed;
        }
        Map<SlotId, EventSlot> byId = found.stream().collect(Collectors.toMap(EventSlot::id, Function.identity()));
        List<Money> prices = hold.slots().stream()
                .map(id -> {
                    EventSlot slot = byId.get(id);
                    if (slot == null) {
                        throw new ValidationException("INV-VAL-0023", id);
                    }
                    return event.priceOf(slot.section());
                })
                .toList();
        // Tutmada en az bir slot vardır (SlotHold denetler).
        return prices.stream().skip(1).reduce(prices.getFirst(), Money::plus);
    }
}
