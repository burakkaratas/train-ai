package com.reservation.inventory.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Etkinliğin sahibi olan sağlayıcının kimliği (ADR-0014). Değer, Keycloak'ın kullanıcıya verdiği değişmez kimliktir
 * (token'daki {@code sub}); kullanıcı adı değişse de değişmez. Kullanıcı tablosu bu serviste yoktur.
 */
public record ProviderId(UUID value) {

    public ProviderId {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
