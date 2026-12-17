package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.SeatHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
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
 * RedisSeatHoldStoreIT}.
 */
class InMemorySeatHoldStore implements SeatHoldStore {

    private final Clock clock;
    private final Map<HoldId, SeatHold> holds = new ConcurrentHashMap<>();
    private volatile boolean available = true;

    InMemorySeatHoldStore(Clock clock) {
        this.clock = clock;
    }

    void down() {
        available = false;
    }

    void up() {
        available = true;
    }

    @Override
    public synchronized HoldAttempt hold(SeatHold hold) {
        if (!available) {
            return new Unavailable();
        }
        Set<SeatId> taken = new HashSet<>(hold.seats());
        taken.retainAll(heldSeats(hold.eventId()));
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
        SeatHold hold = holds.get(id);
        if (hold == null || !hold.eventId().equals(event) || !live(hold)) {
            return new Missing();
        }
        return new Found(hold);
    }

    @Override
    public void release(SeatHold hold) {
        if (available) {
            holds.remove(hold.id());
        }
    }

    @Override
    public Optional<Set<SeatId>> heldAmong(EventId event, Collection<SeatId> seats) {
        if (!available) {
            return Optional.empty();
        }
        Set<SeatId> held = new HashSet<>(seats);
        held.retainAll(heldSeats(event));
        return Optional.of(held);
    }

    private Set<SeatId> heldSeats(EventId event) {
        Set<SeatId> held = new HashSet<>();
        holds.values().stream()
                .filter(hold -> hold.eventId().equals(event) && live(hold))
                .forEach(hold -> held.addAll(hold.seats()));
        return held;
    }

    private boolean live(SeatHold hold) {
        return hold.expiresAt().isAfter(clock.instant());
    }
}
