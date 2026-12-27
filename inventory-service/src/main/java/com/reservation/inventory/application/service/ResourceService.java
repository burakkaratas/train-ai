package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.ResourceCommands;
import com.reservation.inventory.application.port.in.ResourceQueries;
import com.reservation.inventory.application.port.out.CatalogEvents;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.audit.AuditTrail;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Kaynak use case'leri (ADR-0031, ADR-0036, kapatma ADR-0094). */
@Service
@Transactional
class ResourceService implements ResourceCommands, ResourceQueries {

    private static final Duration MAX_SCHEDULE = Duration.ofDays(MAX_SCHEDULE_DAYS);

    private static final Logger LOG = LoggerFactory.getLogger(ResourceService.class);

    private final ResourceRepository resources;
    private final ResourceOccupancy occupancy;
    private final CatalogEvents catalog;
    private final Clock clock;

    ResourceService(ResourceRepository resources, ResourceOccupancy occupancy, CatalogEvents catalog, Clock clock) {
        this.resources = resources;
        this.occupancy = occupancy;
        this.catalog = catalog;
        this.clock = clock;
    }

    @Override
    public Resource define(DefineResourceCommand command, Requester requester) {
        Resource resource = Resource.define(
                ResourceId.newId(clock.millis()),
                requester,
                command.name(),
                command.sections(),
                command.turnover(),
                command.rental());
        resources.add(resource);
        AuditTrail.target(resource.id().value());
        AuditTrail.changed(null, ResourceAudit.of(resource));
        catalog.resourceDefined(resource, clock.instant());
        return resource;
    }

    /**
     * Kapatma (ADR-0094): kaynak, açık aralık tutmaları ve katalog olayı tek işlemde. Satılmış aralıklar kalır: onları
     * booking katalog olayını duyunca iptal saga'sına sokar, saga geri aldırır.
     */
    @Override
    public Resource close(ResourceId id, Requester requester) {
        Instant now = clock.instant();
        Resource resource = find(resources, id);
        Resource closed = resource.close(requester, now);
        if (!resources.close(closed)) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0023", id.value(), now);
        }
        int released = occupancy.releaseHoldsOf(id);
        AuditTrail.target(id.value());
        AuditTrail.changed(ResourceAudit.of(resource), ResourceAudit.of(closed));
        catalog.resourceClosed(closed, now);
        LOG.atInfo()
                .addKeyValue("event.action", "resource.close")
                .addKeyValue("resource.id", id.value())
                .addKeyValue("hold.released", released)
                .log("Resource closed, open range holds released");
        return closed;
    }

    @Override
    @Transactional(readOnly = true)
    public Resource get(ResourceId id) {
        return find(resources, id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Occupation> schedule(ResourceId id, Instant from, Instant to) {
        if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_SCHEDULE) > 0) {
            throw new ValidationException("INV-VAL-0026", from, to, MAX_SCHEDULE_DAYS);
        }
        find(resources, id);
        return occupancy.within(id, new TimeRange(from, to), clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public ResourcePage list(@Nullable ResourceId after, int limit, boolean rentableOnly) {
        // Bir fazla oku (limit+1): sonraki sayfa var mı, ayrı COUNT sorgusu olmadan anlaşılır (EventService ile aynı).
        return page(resources.findOpenAfter(after, limit + 1, rentableOnly), limit);
    }

    @Override
    @Transactional(readOnly = true)
    public ResourcePage listOwned(@Nullable ResourceId before, int limit, boolean rentableOnly, Requester requester) {
        return page(resources.findOwnedBefore(before, limit + 1, rentableOnly, requester.asProvider()), limit);
    }

    private static ResourcePage page(List<Resource> found, int limit) {
        if (found.size() <= limit) {
            return new ResourcePage(found, null);
        }
        List<Resource> page = found.subList(0, limit);
        return new ResourcePage(List.copyOf(page), page.getLast().id());
    }

    /** Kaynak ya da 404. Etkinlik oluştururken de kullanılır. */
    static Resource find(ResourceRepository resources, ResourceId id) {
        return resources
                .findById(id)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0006", id.value()));
    }
}
