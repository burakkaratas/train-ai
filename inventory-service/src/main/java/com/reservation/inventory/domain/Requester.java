package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * İsteği yapan kullanıcı, domain'in gözünden (ADR-0014). Domain Spring Security'yi, token'ı veya rol adlarını bilmez;
 * sahiplik kuralı için yalnızca iki şeye bakar: kim, ve yönetici mi?
 *
 * @param userId token'daki {@code sub}
 * @param admin yönetici sahiplik kuralından muaftır
 */
public record Requester(UUID userId, boolean admin) {

    public Requester {
        Objects.requireNonNull(userId, "userId");
    }

    public static Requester user(UUID userId) {
        return new Requester(userId, false);
    }

    public static Requester administrator(UUID userId) {
        return new Requester(userId, true);
    }

    /** Bu kullanıcı yeni bir etkinlik oluşturursa sahibi o olur. */
    public ProviderId asProvider() {
        return new ProviderId(userId);
    }
}
