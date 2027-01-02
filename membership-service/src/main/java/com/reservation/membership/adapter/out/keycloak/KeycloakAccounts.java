package com.reservation.membership.adapter.out.keycloak;

import com.reservation.membership.application.port.out.Accounts;
import com.reservation.membership.domain.Account;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.RemoteError;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;

/** {@link Accounts} portunun gerçekleştirimi (ADR-0108). 404 silinmiş hesaptır; başka her hata çağırana kalır. */
@Component
@ImportHttpServices(group = "keycloak", types = KeycloakUsersClient.class)
class KeycloakAccounts implements Accounts {

    private static final int NOT_FOUND = 404;

    private final KeycloakUsersClient users;

    KeycloakAccounts(KeycloakUsersClient users) {
        this.users = users;
    }

    @Override
    public Optional<Account> find(UUID customerId) {
        KeycloakUsersClient.User user;
        try {
            user = users.user(customerId);
        } catch (ApiCallException failure) {
            if (isMissing(failure)) {
                return Optional.empty();
            }
            throw failure;
        }
        Long created = user.createdTimestamp();
        String accepted = attribute(user.attributes(), "terms_and_conditions");
        return Optional.of(new Account(
                user.email(),
                user.firstName(),
                user.lastName(),
                attribute(user.attributes(), "locale"),
                created == null ? null : Instant.ofEpochMilli(created),
                accepted == null ? null : Instant.ofEpochSecond(Long.parseLong(accepted))));
    }

    @Override
    public void delete(UUID customerId) {
        try {
            users.delete(customerId);
        } catch (ApiCallException failure) {
            if (!isMissing(failure)) {
                throw failure;
            }
        }
    }

    private static boolean isMissing(ApiCallException failure) {
        RemoteError remote = failure.remote();
        return remote != null && remote.status() == NOT_FOUND;
    }

    private static @Nullable String attribute(@Nullable Map<String, List<String>> attributes, String name) {
        List<String> values = attributes == null ? List.of() : attributes.getOrDefault(name, List.of());
        return values.isEmpty() ? null : values.getFirst();
    }
}
