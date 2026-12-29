package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.HoldQuota;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ProviderId;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Bellek içi kota; {@code down()} sayaca ulaşılamıyormuş gibi yapar. Gerçeği {@code RedisHoldQuota}. */
class InMemoryHoldQuota implements HoldQuota {

    private record Owner(UUID customer, ProviderId provider) {}

    private final Map<Owner, Map<HoldId, Instant>> open = new HashMap<>();
    private final Clock clock;
    private boolean down;

    InMemoryHoldQuota(Clock clock) {
        this.clock = clock;
    }

    void down() {
        down = true;
    }

    int openHolds(UUID customer, ProviderId provider) {
        Map<HoldId, Instant> holds = open.computeIfAbsent(new Owner(customer, provider), _ -> new HashMap<>());
        holds.values().removeIf(expiresAt -> !expiresAt.isAfter(clock.instant()));
        return holds.size();
    }

    @Override
    public Reservation reserve(UUID customer, ProviderId provider, HoldId hold, int limit, Instant expiresAt) {
        if (down) {
            return Reservation.UNAVAILABLE;
        }
        if (openHolds(customer, provider) >= limit) {
            return Reservation.EXCEEDED;
        }
        open.computeIfAbsent(new Owner(customer, provider), _ -> new HashMap<>())
                .put(hold, expiresAt);
        return Reservation.RESERVED;
    }

    @Override
    public void release(UUID customer, ProviderId provider, HoldId hold) {
        open.getOrDefault(new Owner(customer, provider), new HashMap<>()).remove(hold);
    }
}
