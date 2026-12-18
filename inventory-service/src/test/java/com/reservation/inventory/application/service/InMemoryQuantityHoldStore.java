package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.SectionCode;
import java.time.Clock;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bellek içi, sahte adet tutma deposu: Redis'in yerine. Süre saatle denetlenir. {@link #down()} Redis'e
 * ulaşılamıyormuş gibi davranır. Gerçek depo (Lua betikleri, sayaç): {@code RedisQuantityHoldStoreIT}.
 */
class InMemoryQuantityHoldStore implements QuantityHoldStore {

    private final Clock clock;
    private final Map<HoldId, QuantityHold> holds = new ConcurrentHashMap<>();
    private volatile boolean available = true;

    InMemoryQuantityHoldStore(Clock clock) {
        this.clock = clock;
    }

    void down() {
        available = false;
    }

    void up() {
        available = true;
    }

    @Override
    public synchronized HoldAttempt hold(QuantityHold hold, int limit) {
        if (!available) {
            return new Unavailable();
        }
        int held = heldIn(hold.eventId(), hold.section());
        if (held + hold.quantity() > limit) {
            return new Full(Math.max(0, limit - held));
        }
        holds.put(hold.id(), hold);
        return new Held();
    }

    @Override
    public Lookup find(EventId event, SectionCode section, HoldId id) {
        if (!available) {
            return new Unavailable();
        }
        QuantityHold hold = holds.get(id);
        if (hold == null || !hold.eventId().equals(event) || !hold.section().equals(section) || !live(hold)) {
            return new Missing();
        }
        return new Found(hold);
    }

    @Override
    public void release(QuantityHold hold) {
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
    public OptionalInt held(EventId event, SectionCode section) {
        return available ? OptionalInt.of(heldIn(event, section)) : OptionalInt.empty();
    }

    /** Depodaki tutmaların sayısı (süresi geçenler dahil). */
    int storedHolds() {
        return holds.size();
    }

    private int heldIn(EventId event, SectionCode section) {
        return holds.values().stream()
                .filter(hold -> hold.eventId().equals(event) && hold.section().equals(section) && live(hold))
                .mapToInt(QuantityHold::quantity)
                .sum();
    }

    private boolean live(QuantityHold hold) {
        return hold.expiresAt().isAfter(clock.instant());
    }
}
