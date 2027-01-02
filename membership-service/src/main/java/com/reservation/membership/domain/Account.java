package com.reservation.membership.domain;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Kullanıcının Keycloak'taki kişisel verisi (ADR-0108). Saklanmaz ve yayınlanmaz; yalnızca sahibine gösterilir.
 *
 * @param termsAcceptedAt kayıt formunda koşulların kabul edildiği an; kabul istenmeden açılmış hesapta yok
 */
public record Account(
        @Nullable String email,
        @Nullable String firstName,
        @Nullable String lastName,
        @Nullable String locale,
        @Nullable Instant registeredAt,
        @Nullable Instant termsAcceptedAt) {

    /** Kişisel veri loga düşmesin. */
    @Override
    public String toString() {
        return "Account[***]";
    }
}
