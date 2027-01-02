package com.reservation.notification.adapter.out.keycloak;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * Keycloak Admin API'nin kullanıcı ucu (ADR-0108). Adres {@code spring.http.serviceclient.keycloak.base-url} (realm'in
 * yönetim adresi). Token ayrı bir istemci kaydından: aynı servis hesabı, {@code kc-admin-api} kapsamıyla; Keycloak
 * 26.8.2'den beri Admin API kapsamı taşımayan token'ı 401 ile reddeder. Öbür servislere giden token kapsamı taşımaz.
 */
@HttpExchange("/users")
@ClientRegistrationId(KeycloakUsersClient.REGISTRATION_ID)
interface KeycloakUsersClient {

    String REGISTRATION_ID = "keycloak-admin";

    @GetExchange("/{id}")
    User user(@PathVariable UUID id);

    /** Kullanıcının yalnızca gereken alanları; dil {@code locale} özniteliğinde. */
    record User(@Nullable String email, @Nullable Map<String, List<String>> attributes) {

        @Override
        public String toString() {
            return "User[***]";
        }
    }
}
