package com.ticketing.event.adapter.out.persistence;

import com.ticketing.event.application.port.out.EventSeatRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventSeat;
import com.ticketing.event.domain.HoldId;
import com.ticketing.event.domain.SeatHold;
import com.ticketing.event.domain.SeatId;
import com.ticketing.event.domain.SectionCode;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link EventSeatRepository} portunun PostgreSQL gerçekleştirimi (ADR-0031, ADR-0032). */
@Repository
class JpaEventSeatRepository implements EventSeatRepository {

    private final EventSeatJpaRepository entities;

    JpaEventSeatRepository(EventSeatJpaRepository entities) {
        this.entities = entities;
    }

    /** {@code MANDATORY}: koltuklar yayınlamayla aynı işlemde oluşur; biri olup öbürü olmayamaz. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int createFor(Event event) {
        return entities.createFor(event.id().value(), event.venueId().value());
    }

    @Override
    public List<EventSeat> findBySection(EventId event, SectionCode section, Instant now) {
        return entities.findBySection(event.value(), section.value()).stream()
                .map(seat -> seat.toDomain(now))
                .toList();
    }

    @Override
    public List<EventSeat> findByIds(EventId event, Collection<SeatId> seats, Instant now) {
        return entities.findByIds(event.value(), uuids(seats)).stream()
                .map(seat -> seat.toDomain(now))
                .toList();
    }

    /** {@code MANDATORY}: eksik yazılırsa çağıranın işlemi geri alınmalı; işlem olmadan yazılan satırlar kalırdı. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdInDatabase(SeatHold hold, Instant now) {
        int written = entities.hold(
                hold.eventId().value(), uuids(hold.seats()), hold.id().value(), hold.holderId(), hold.expiresAt(), now);
        return written == hold.seats().size();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SeatHold> findHeldInDatabase(EventId event, HoldId id, Instant now) {
        List<EventSeatEntity> held = entities.findHeld(event.value(), id.value(), now);
        if (held.isEmpty()) {
            return Optional.empty();
        }
        EventSeatEntity first = held.getFirst();
        return Optional.of(new SeatHold(
                id,
                event,
                Objects.requireNonNull(first.holdOwner()),
                held.stream().map(EventSeatEntity::seatId).toList(),
                Objects.requireNonNull(first.heldUntil())));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int releaseInDatabase(EventId event, HoldId id) {
        return entities.release(event.value(), id.value());
    }

    private static List<UUID> uuids(Collection<SeatId> seats) {
        return seats.stream().map(SeatId::value).toList();
    }
}
