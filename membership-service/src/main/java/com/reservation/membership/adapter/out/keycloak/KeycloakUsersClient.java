package com.reservation.membership.adapter.out.keycloak;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * Keycloak Admin API'nin kullanıcı ucu (ADR-0108). Token ayrı bir istemci kaydından: aynı servis hesabı,
 * {@code kc-admin-api} kapsamı ve {@code manage-users} rolüyle.
 */
@HttpExchange("/users")
@ClientRegistrationId(KeycloakUsersClient.REGISTRATION_ID)
interface KeycloakUsersClient {

    String REGISTRATION_ID = "keycloak-admin";

    @GetExchange("/{id}")
    User user(@PathVariable UUID id);

    @DeleteExchange("/{id}")
    void delete(@PathVariable UUID id);

    /** Kullanıcının yalnızca gereken alanları. */
    record User(
            @Nullable String email,
            @Nullable String firstName,
            @Nullable String lastName,
            @Nullable Long createdTimestamp,
            @Nullable Map<String, List<String>> attributes) {

        @Override
        public String toString() {
            return "User[***]";
        }
    }
}
