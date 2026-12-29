package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SlotStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Bellek içi, sahte slot deposu: gerçek depo gibi slotları kaynağın sıralarından kurar, tutmayı satırın üstüne
 * yazar ve süresini okurken denetler. Gerçek depodaki tek {@code INSERT ... SELECT} ve koşullu {@code UPDATE}:
 * {@code JpaResourceAndSlotRepositoryIT}, {@code JpaSlotHoldIT}.
 *
 * <p>Gerçek depo eksik yazılan tutmayı işlemin geri alınmasına bırakır; burada işlem yok, bu yüzden önce denetler sonra
 * yazar. Davranış (hepsi ya da hiçbiri) aynı.
 */
class InMemoryEventSlotRepository implements EventSlotRepository {

    private final ResourceRepository resources;
    private final Map<EventId, List<Row>> slots = new ConcurrentHashMap<>();
    private final Map<HoldId, SlotSale> sales = new ConcurrentHashMap<>();

    InMemoryEventSlotRepository(ResourceRepository resources) {
        this.resources = resources;
    }

    @Override
    public int createFor(Event event) {
        List<Row> created = new ArrayList<>();
        for (Section section :
                resources.findById(event.resourceId()).orElseThrow().sections()) {
            for (SlotRow row : section.rows()) {
                for (int number = 1; number <= row.slots(); number++) {
                    created.add(new Row(new EventSlot(
                            new SlotId(UUID.randomUUID()), section.code(), row.label(), number, SlotStatus.AVAILABLE)));
                }
            }
        }
        if (slots.putIfAbsent(event.id(), List.copyOf(created)) != null) {
            throw new IllegalStateException("slotlar zaten var: " + event.id());
        }
        return created.size();
    }

    @Override
    public List<EventSlot> findBySection(EventId event, SectionCode section, Instant now) {
        return rows(event).stream()
                .filter(row -> row.slot.section().equals(section))
                .map(row -> row.toDomain(now))
                .toList();
    }

    @Override
    public List<EventSlot> findByIds(EventId event, Collection<SlotId> ids, Instant now) {
        return rows(event).stream()
                .filter(row -> ids.contains(row.slot.id()))
                .map(row -> row.toDomain(now))
                .toList();
    }

    @Override
    public synchronized boolean holdInDatabase(SlotHold hold, Instant now) {
        List<Row> free = rows(hold.eventId()).stream()
                .filter(row -> hold.slots().contains(row.slot.id()))
                .filter(row -> row.slot.status() == SlotStatus.AVAILABLE && !row.isHeldAt(now))
                .toList();
        if (free.size() != hold.slots().size()) {
            return false;
        }
        free.forEach(row -> {
            row.hold = hold.id();
            row.owner = hold.holderId();
            row.until = hold.expiresAt();
            row.price = hold.price();
        });
        return true;
    }

    @Override
    public Optional<SlotHold> findHeldInDatabase(EventId event, HoldId id, Instant now) {
        List<Row> held = rows(event).stream()
                .filter(row -> id.equals(row.hold) && row.isHeldAt(now))
                .toList();
        if (held.isEmpty()) {
            return Optional.empty();
        }
        Row first = held.getFirst();
        return Optional.of(new SlotHold(
                id,
                event,
                Objects.requireNonNull(first.owner),
                held.stream().map(row -> row.slot.id()).toList(),
                Objects.requireNonNull(first.until),
                first.price));
    }

    @Override
    public synchronized int releaseInDatabase(EventId event, HoldId id) {
        List<Row> held = rows(event).stream().filter(row -> id.equals(row.hold)).toList();
        held.forEach(row -> {
            row.hold = null;
            row.owner = null;
            row.until = null;
        });
        return held.size();
    }

    @Override
    public synchronized SaleOutcome sell(SlotSale sale, Instant now) {
        if (sales.containsKey(sale.holdId())) {
            return SaleOutcome.ALREADY_SOLD;
        }
        List<Row> sellable = rows(sale.eventId()).stream()
                .filter(row -> sale.slots().contains(row.slot.id()))
                .filter(row -> row.slot.status() == SlotStatus.AVAILABLE)
                .filter(row -> !row.isHeldAt(now) || sale.holdId().equals(row.hold))
                .toList();
        if (sellable.size() != sale.slots().size()) {
            return SaleOutcome.LOST;
        }
        sellable.forEach(row -> {
            row.slot = new EventSlot(
                    row.slot.id(), row.slot.section(), row.slot.row(), row.slot.number(), SlotStatus.SOLD);
            row.hold = null;
            row.owner = null;
            row.until = null;
        });
        sales.put(sale.holdId(), sale);
        return SaleOutcome.SOLD;
    }

    @Override
    public Optional<SlotSale> findSale(HoldId id) {
        return Optional.ofNullable(sales.get(id));
    }

    @Override
    public synchronized boolean releaseSale(SlotSale sale, Instant now) {
        if (sales.remove(sale.holdId()) == null) {
            return false;
        }
        rows(sale.eventId()).stream()
                .filter(row -> sale.slots().contains(row.slot.id()))
                .forEach(row -> row.slot = new EventSlot(
                        row.slot.id(), row.slot.section(), row.slot.row(), row.slot.number(), SlotStatus.AVAILABLE));
        return true;
    }

    /** Test yardımcısı: slotu satışsız, elle satılmış yapar (başkasının satışı). */
    void sell(EventId event, SlotId id) {
        rows(event).stream()
                .filter(row -> row.slot.id().equals(id))
                .forEach(row -> row.slot = new EventSlot(
                        row.slot.id(), row.slot.section(), row.slot.row(), row.slot.number(), SlotStatus.SOLD));
    }

    private List<Row> rows(EventId event) {
        return slots.getOrDefault(event, List.of());
    }

    /** Tablonun bir satırı: kalıcı durum ve (Redis kapalıyken yazılan) tutma. */
    private static final class Row {

        EventSlot slot;

        @Nullable
        HoldId hold;

        @Nullable
        UUID owner;

        @Nullable
        Instant until;

        @Nullable
        Money price;

        Row(EventSlot slot) {
            this.slot = slot;
        }

        boolean isHeldAt(Instant now) {
            return until != null && until.isAfter(now);
        }

        EventSlot toDomain(Instant now) {
            return slot.status() == SlotStatus.AVAILABLE && isHeldAt(now)
                    ? new EventSlot(slot.id(), slot.section(), slot.row(), slot.number(), SlotStatus.HELD)
                    : slot;
        }
    }
}
