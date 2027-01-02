package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.MembershipRepository;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.ProviderId;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Bellek içi üyelik kopyası; gerçeği {@code JdbcMembershipRepository}. */
class InMemoryMembershipRepository implements MembershipRepository {

    private final Map<UUID, Membership> memberships = new ConcurrentHashMap<>();

    @Override
    public Optional<Membership> findValid(UUID customer, ProviderId provider, Instant now) {
        return memberships.values().stream()
                .filter(it ->
                        it.customerId().equals(customer) && it.providerId().equals(provider))
                .filter(it -> it.validUntil().isAfter(now))
                .findFirst();
    }

    @Override
    public void delete(UUID membership) {
        memberships.remove(membership);
    }

    @Override
    public boolean saveIfNewer(Membership membership) {
        Membership known = memberships.get(membership.id());
        if (known != null && known.version() >= membership.version()) {
            return false;
        }
        memberships.put(membership.id(), membership);
        return true;
    }
}
