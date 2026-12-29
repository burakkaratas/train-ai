package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotSale;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/** {@link EventSlotRepository} portunun PostgreSQL gerçekleştirimi (ADR-0031, ADR-0032). */
@Repository
class JpaEventSlotRepository implements EventSlotRepository {

    private final EventSlotJpaRepository entities;
    private final SaleRows sales;
    private final JdbcClient jdbc;

    JpaEventSlotRepository(EventSlotJpaRepository entities, SaleRows sales, JdbcClient jdbc) {
        this.entities = entities;
        this.sales = sales;
        this.jdbc = jdbc;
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
        Money price = hold.price();
        int written = entities.hold(
                hold.eventId().value(),
                uuids(hold.slots()),
                hold.id().value(),
                hold.holderId(),
                hold.expiresAt(),
                price == null ? null : price.amount(),
                price == null ? null : price.currency().getCurrencyCode(),
                now);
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
                Objects.requireNonNull(first.heldUntil()),
                first.holdPrice()));
    }

    @Override
    @Transactional
    public int releaseInDatabase(EventId event, HoldId id) {
        return entities.release(event.value(), id.value());
    }

    /**
     * Önce satış satırı (birincil anahtar: aynı tutmanın iki onayı burada sıraya girer), sonra slotlar. Koşul
     * {@code WHERE}'de, {@link #holdInDatabase} gibi: boş ve tabloda başkasının geçerli tutması yok. Eksik yazılırsa
     * işlem geri alınır, satış satırı da gider.
     */
    @Override
    @Transactional
    public SaleOutcome sell(SlotSale sale, Instant now) {
        if (!sales.insert(
                SaleRows.Kind.SLOT,
                sale,
                sale.eventId().value(),
                null,
                sale.slots().size(),
                null)) {
            return SaleOutcome.ALREADY_SOLD;
        }
        int sold = jdbc.sql("""
                        update event_slot
                        set status = 'SOLD', sale_id = :hold, hold_id = null, hold_owner = null, held_until = null,
                            hold_price_amount = null, hold_price_currency = null
                        where event_id = :event and id in (:slots)
                          and status = 'AVAILABLE'
                          and (hold_id = :hold or held_until is null or held_until <= :now)""")
                .param("hold", sale.holdId().value())
                .param("event", sale.eventId().value())
                .param("slots", uuids(sale.slots()))
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        if (sold != sale.slots().size()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return SaleOutcome.LOST;
        }
        return SaleOutcome.SOLD;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SlotSale> findSale(HoldId id) {
        return sales.find(SaleRows.Kind.SLOT, id)
                .map(row -> new SlotSale(
                        row.holdId(),
                        new EventId(Objects.requireNonNull(row.eventId(), "eventId")),
                        row.holderId(),
                        jdbc
                                .sql("select id from event_slot where sale_id = :hold order by row_position, number")
                                .param("hold", id.value())
                                .query(UUID.class)
                                .list()
                                .stream()
                                .map(slot -> new SlotId(Objects.requireNonNull(slot)))
                                .toList(),
                        row.price(),
                        row.soldBy(),
                        row.soldAt()));
    }

    /** Satış satırı önce: aynı satışın iki geri alması burada sıraya girer; ikincisi hiçbir şey yazmaz. */
    @Override
    @Transactional
    public boolean releaseSale(SlotSale sale, Instant now) {
        if (!sales.release(sale.holdId(), now)) {
            return false;
        }
        jdbc.sql("""
                        update event_slot set status = 'AVAILABLE', sale_id = null
                        where event_id = :event and sale_id = :hold""")
                .param("event", sale.eventId().value())
                .param("hold", sale.holdId().value())
                .update();
        return true;
    }

    private static List<UUID> uuids(Collection<SlotId> slots) {
        return slots.stream().map(SlotId::value).toList();
    }
}
