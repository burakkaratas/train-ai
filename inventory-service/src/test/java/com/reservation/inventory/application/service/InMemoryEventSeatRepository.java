package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.EventSeatRepository;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.SeatStatus;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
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
 * Bellek içi, sahte koltuk deposu: gerçek depo gibi koltukları kaynağın sıralarından kurar, tutmayı satırın üstüne
 * yazar ve süresini okurken denetler. Gerçek depodaki tek {@code INSERT ... SELECT} ve koşullu {@code UPDATE}:
 * {@code JpaResourceAndSeatRepositoryIT}, {@code JpaSeatHoldIT}.
 *
 * <p>Gerçek depo eksik yazılan tutmayı işlemin geri alınmasına bırakır; burada işlem yok, bu yüzden önce denetler sonra
 * yazar. Davranış (hepsi ya da hiçbiri) aynı.
 */
class InMemoryEventSeatRepository implements EventSeatRepository {

    private final ResourceRepository resources;
    private final Map<EventId, List<Row>> seats = new ConcurrentHashMap<>();

    InMemoryEventSeatRepository(ResourceRepository resources) {
        this.resources = resources;
    }

    @Override
    public int createFor(Event event) {
        List<Row> created = new ArrayList<>();
        for (Section section :
                resources.findById(event.resourceId()).orElseThrow().sections()) {
            for (SeatRow row : section.rows()) {
                for (int number = 1; number <= row.seats(); number++) {
                    created.add(new Row(new EventSeat(
                            new SeatId(UUID.randomUUID()), section.code(), row.label(), number, SeatStatus.AVAILABLE)));
                }
            }
        }
        if (seats.putIfAbsent(event.id(), List.copyOf(created)) != null) {
            throw new IllegalStateException("koltuklar zaten var: " + event.id());
        }
        return created.size();
    }

    @Override
    public List<EventSeat> findBySection(EventId event, SectionCode section, Instant now) {
        return rows(event).stream()
                .filter(row -> row.seat.section().equals(section))
                .map(row -> row.toDomain(now))
                .toList();
    }

    @Override
    public List<EventSeat> findByIds(EventId event, Collection<SeatId> ids, Instant now) {
        return rows(event).stream()
                .filter(row -> ids.contains(row.seat.id()))
                .map(row -> row.toDomain(now))
                .toList();
    }

    @Override
    public synchronized boolean holdInDatabase(SeatHold hold, Instant now) {
        List<Row> free = rows(hold.eventId()).stream()
                .filter(row -> hold.seats().contains(row.seat.id()))
                .filter(row -> row.seat.status() == SeatStatus.AVAILABLE && !row.isHeldAt(now))
                .toList();
        if (free.size() != hold.seats().size()) {
            return false;
        }
        free.forEach(row -> {
            row.hold = hold.id();
            row.owner = hold.holderId();
            row.until = hold.expiresAt();
        });
        return true;
    }

    @Override
    public Optional<SeatHold> findHeldInDatabase(EventId event, HoldId id, Instant now) {
        List<Row> held = rows(event).stream()
                .filter(row -> id.equals(row.hold) && row.isHeldAt(now))
                .toList();
        if (held.isEmpty()) {
            return Optional.empty();
        }
        Row first = held.getFirst();
        return Optional.of(new SeatHold(
                id,
                event,
                Objects.requireNonNull(first.owner),
                held.stream().map(row -> row.seat.id()).toList(),
                Objects.requireNonNull(first.until)));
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

    /** Test yardımcısı: satış step-05'te; şimdilik koltuğu elle satılmış yapar. */
    void sell(EventId event, SeatId id) {
        rows(event).stream()
                .filter(row -> row.seat.id().equals(id))
                .forEach(row -> row.seat = new EventSeat(
                        row.seat.id(), row.seat.section(), row.seat.row(), row.seat.number(), SeatStatus.SOLD));
    }

    private List<Row> rows(EventId event) {
        return seats.getOrDefault(event, List.of());
    }

    /** Tablonun bir satırı: kalıcı durum ve (Redis kapalıyken yazılan) tutma. */
    private static final class Row {

        EventSeat seat;

        @Nullable
        HoldId hold;

        @Nullable
        UUID owner;

        @Nullable
        Instant until;

        Row(EventSeat seat) {
            this.seat = seat;
        }

        boolean isHeldAt(Instant now) {
            return until != null && until.isAfter(now);
        }

        EventSeat toDomain(Instant now) {
            return seat.status() == SeatStatus.AVAILABLE && isHeldAt(now)
                    ? new EventSeat(seat.id(), seat.section(), seat.row(), seat.number(), SeatStatus.HELD)
                    : seat;
        }
    }
}
