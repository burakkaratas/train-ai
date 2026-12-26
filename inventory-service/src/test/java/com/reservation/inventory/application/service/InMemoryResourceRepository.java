package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Bellek içi, sahte kaynak deposu ({@link EventServiceTest}, {@link ResourceServiceTest}). */
class InMemoryResourceRepository implements ResourceRepository {

    private final Map<ResourceId, Resource> resources = new ConcurrentHashMap<>();

    @Override
    public void add(Resource resource) {
        if (resources.putIfAbsent(resource.id(), resource) != null) {
            throw new IllegalStateException("kaynak zaten var: " + resource.id());
        }
    }

    @Override
    public Optional<Resource> findById(ResourceId id) {
        return Optional.ofNullable(resources.get(id));
    }

    @Override
    public boolean close(Resource closed) {
        Resource open = resources.get(closed.id());
        if (open == null || open.isClosed()) {
            return false;
        }
        resources.put(closed.id(), closed);
        return true;
    }
}
