package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.EventSeatRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SectionCode;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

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
        return entities.createFor(event.id().value(), event.resourceId().value());
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventSeat> findBySection(EventId event, SectionCode section, Instant now) {
        return entities.findBySection(event.value(), section.value()).stream()
                .map(seat -> seat.toDomain(now))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventSeat> findByIds(EventId event, Collection<SeatId> seats, Instant now) {
        return entities.findByIds(event.value(), uuids(seats)).stream()
                .map(seat -> seat.toDomain(now))
                .toList();
    }

    /**
     * Kendi işleminde (ADR-0033): servis Redis'i işlem dışında bekler, yedek yazma burada başlar ve biter. Eksik yazılırsa
     * işlem geri alınır; çağıranın geri alacağı bir işlem yoktur.
     */
    @Override
    @Transactional
    public boolean holdInDatabase(SeatHold hold, Instant now) {
        int written = entities.hold(
                hold.eventId().value(), uuids(hold.seats()), hold.id().value(), hold.holderId(), hold.expiresAt(), now);
        if (written != hold.seats().size()) {
            // Denetimden bu yana biri koltuklardan birini aldı: yazılan satırlar da geri alınır, hepsi ya da hiçbiri.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return false;
        }
        return true;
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
    @Transactional
    public int releaseInDatabase(EventId event, HoldId id) {
        return entities.release(event.value(), id.value());
    }

    private static List<UUID> uuids(Collection<SeatId> seats) {
        return seats.stream().map(SeatId::value).toList();
    }
}
