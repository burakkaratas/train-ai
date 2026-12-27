package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import org.jspecify.annotations.Nullable;

/** Bellek içi, sahte kaynak deposu ({@link EventServiceTest}, {@link ResourceServiceTest}). */
class InMemoryResourceRepository implements ResourceRepository {

    // Anahtara göre sıralı: findOpenAfter bir keyset sorgusudur; sıra UUID v7 için PostgreSQL'inkiyle aynı (bkz.
    // InMemoryEventRepository).
    private final ConcurrentNavigableMap<UUID, Resource> resources = new ConcurrentSkipListMap<>();

    @Override
    public void add(Resource resource) {
        if (resources.putIfAbsent(resource.id().value(), resource) != null) {
            throw new IllegalStateException("kaynak zaten var: " + resource.id());
        }
    }

    @Override
    public Optional<Resource> findById(ResourceId id) {
        return Optional.ofNullable(resources.get(id.value()));
    }

    @Override
    public boolean close(Resource closed) {
        Resource open = resources.get(closed.id().value());
        if (open == null || open.isClosed()) {
            return false;
        }
        resources.put(closed.id().value(), closed);
        return true;
    }

    @Override
    public List<Resource> findOpenAfter(@Nullable ResourceId after, int limit, boolean rentableOnly) {
        var tail = after == null ? resources : resources.tailMap(after.value(), false);
        return tail.values().stream()
                .filter(resource -> !resource.isClosed())
                .filter(resource -> !rentableOnly || resource.rental() != null)
                .limit(limit)
                .toList();
    }

    @Override
    public List<Resource> findOwnedBefore(
            @Nullable ResourceId before, int limit, boolean rentableOnly, ProviderId owner) {
        var head = before == null ? resources : resources.headMap(before.value(), false);
        return head.descendingMap().values().stream()
                .filter(resource -> resource.ownerId().equals(owner))
                .filter(resource -> !rentableOnly || resource.rental() != null)
                .limit(limit)
                .toList();
    }
}
