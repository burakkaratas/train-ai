package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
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

/** {@link EventSlotRepository} portunun PostgreSQL gerçekleştirimi (ADR-0031, ADR-0032). */
@Repository
class JpaEventSlotRepository implements EventSlotRepository {

    private final EventSlotJpaRepository entities;

    JpaEventSlotRepository(EventSlotJpaRepository entities) {
        this.entities = entities;
    }

    /** {@code MANDATORY}: slotlar yayınlamayla aynı işlemde oluşur; biri olup öbürü olmayamaz. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int createFor(Event event) {
        return entities.createFor(event.id().value(), event.resourceId().value());
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventSlot> findBySection(EventId event, SectionCode section, Instant now) {
        return entities.findBySection(event.value(), section.value()).stream()
                .map(slot -> slot.toDomain(now))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventSlot> findByIds(EventId event, Collection<SlotId> slots, Instant now) {
        return entities.findByIds(event.value(), uuids(slots)).stream()
                .map(slot -> slot.toDomain(now))
                .toList();
    }

    /**
     * Kendi işleminde (ADR-0033): servis Redis'i işlem dışında bekler, yedek yazma burada başlar ve biter. Eksik yazılırsa
     * işlem geri alınır; çağıranın geri alacağı bir işlem yoktur.
     */
    @Override
    @Transactional
    public boolean holdInDatabase(SlotHold hold, Instant now) {
        int written = entities.hold(
                hold.eventId().value(), uuids(hold.slots()), hold.id().value(), hold.holderId(), hold.expiresAt(), now);
        if (written != hold.slots().size()) {
            // Denetimden bu yana biri slotlardan birini aldı: yazılan satırlar da geri alınır, hepsi ya da hiçbiri.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return false;
        }
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SlotHold> findHeldInDatabase(EventId event, HoldId id, Instant now) {
        List<EventSlotEntity> held = entities.findHeld(event.value(), id.value(), now);
        if (held.isEmpty()) {
            return Optional.empty();
        }
        EventSlotEntity first = held.getFirst();
        return Optional.of(new SlotHold(
                id,
                event,
                Objects.requireNonNull(first.holdOwner()),
                held.stream().map(EventSlotEntity::slotId).toList(),
                Objects.requireNonNull(first.heldUntil())));
    }

    @Override
    @Transactional
    public int releaseInDatabase(EventId event, HoldId id) {
        return entities.release(event.value(), id.value());
    }

    private static List<UUID> uuids(Collection<SlotId> slots) {
        return slots.stream().map(SlotId::value).toList();
    }
}
