package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.ResourceQueries.ResourcePage;
import com.reservation.inventory.domain.ResourceId;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Bir sayfa kaynak; {@code next} sonraki sayfanın {@code after} değeri, son sayfada yok (EventPageResponse gibi). */
record ResourcePageResponse(
        List<ResourceResponse> items, @Nullable UUID next) {

    static ResourcePageResponse from(ResourcePage page) {
        ResourceId next = page.next();
        return new ResourcePageResponse(
                page.items().stream().map(ResourceResponse::from).toList(), next == null ? null : next.value());
    }
}
