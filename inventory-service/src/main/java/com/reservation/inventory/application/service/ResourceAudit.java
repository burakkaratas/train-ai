package com.reservation.inventory.application.service;

import com.reservation.inventory.domain.Resource;
import java.time.Duration;
import java.util.List;

/**
 * Kaynağın denetim kaydındaki hâli (ADR-0088): adı, bölümlerinin kodları, hazırlanma süresi, kiralanabilir mi.
 * Bölümlerin düzeni (sıralar, slotlar) kayıtta yer tutmaz; kaynağın kendisinde.
 */
record ResourceAudit(String name, List<String> sections, Duration turnover, boolean rentable, boolean closed) {

    static ResourceAudit of(Resource resource) {
        return new ResourceAudit(
                resource.name(),
                resource.sections().stream()
                        .map(section -> section.code().value())
                        .toList(),
                resource.turnover(),
                resource.rental() != null,
                resource.isClosed());
    }
}
