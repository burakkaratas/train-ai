package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import java.time.Clock;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bellek içi, sahte tutma deposu: Redis'in yerine. Süre saatle denetlenir. {@link #down()} Redis'e ulaşılamıyormuş
 * gibi davranır: her çağrı {@link Unavailable} ya da boş döner. Gerçek depo (Lua betikleri): {@code
 * RedisSlotHoldStoreIT}.
 */
class InMemorySlotHoldStore implements SlotHoldStore {

    private final Clock clock;
    private final Map<HoldId, SlotHold> holds = new ConcurrentHashMap<>();
    private volatile boolean available = true;

    InMemorySlotHoldStore(Clock clock) {
        this.clock = clock;
    }

    void down() {
        available = false;
    }

    void up() {
        available = true;
    }

    @Override
    public synchronized HoldAttempt hold(SlotHold hold) {
        if (!available) {
            return new Unavailable();
        }
        Set<SlotId> taken = new HashSet<>(hold.slots());
        taken.retainAll(heldSlots(hold.eventId()));
        if (!taken.isEmpty()) {
            return new Taken(taken);
        }
        holds.put(hold.id(), hold);
        return new Held();
    }

    @Override
    public Lookup find(EventId event, HoldId id) {
        if (!available) {
            return new Unavailable();
        }
        SlotHold hold = holds.get(id);
        if (hold == null || !hold.eventId().equals(event) || !live(hold)) {
            return new Missing();
        }
        return new Found(hold);
    }

    @Override
    public void release(SlotHold hold) {
        if (available) {
            holds.remove(hold.id());
        }
    }

    @Override
    public void releaseAll(EventId event) {
        if (available) {
            holds.values().removeIf(hold -> hold.eventId().equals(event));
        }
    }

    @Override
    public Optional<Set<SlotId>> heldAmong(EventId event, Collection<SlotId> slots) {
        if (!available) {
            return Optional.empty();
        }
        Set<SlotId> held = new HashSet<>(slots);
        held.retainAll(heldSlots(event));
        return Optional.of(held);
    }

    private Set<SlotId> heldSlots(EventId event) {
        Set<SlotId> held = new HashSet<>();
        holds.values().stream()
                .filter(hold -> hold.eventId().equals(event) && live(hold))
                .forEach(hold -> held.addAll(hold.slots()));
        return held;
    }

    private boolean live(SlotHold hold) {
        return hold.expiresAt().isAfter(clock.instant());
    }
}
