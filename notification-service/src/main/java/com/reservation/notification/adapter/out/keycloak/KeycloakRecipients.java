package com.reservation.notification.adapter.out.keycloak;

import com.reservation.notification.application.port.out.Recipients;
import com.reservation.notification.domain.Recipient;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.RemoteError;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * {@link Recipients} portunun gerçekleştirimi (ADR-0108). 404 silinmiş hesaptır: alıcı yok. Başka her hata (ulaşılamadı,
 * 401, 5xx, devre açık) çağırana kalır; dinleyici yeniden dener, denemeler biterse olay DLT'ye.
 *
 * <p>Yanıt saklanmaz: önbellek, silinen hesabın adresini süresi dolana kadar yaşatırdı.
 */
@Component
@ImportHttpServices(group = "keycloak", types = KeycloakUsersClient.class)
class KeycloakRecipients implements Recipients {

    private static final int NOT_FOUND = 404;

    /** Kullanıcının dili yoksa: Keycloak'ın varsayılanı (ADR-0034). */
    private static final Locale DEFAULT_LOCALE = Locale.forLanguageTag("tr");

    private final KeycloakUsersClient users;

    KeycloakRecipients(KeycloakUsersClient users) {
        this.users = users;
    }

    @Override
    public Optional<Recipient> find(UUID customerId) {
        KeycloakUsersClient.User user;
        try {
            user = users.user(customerId);
        } catch (ApiCallException failure) {
            RemoteError remote = failure.remote();
            if (remote != null && remote.status() == NOT_FOUND) {
                return Optional.empty();
            }
            throw failure;
        }
        String email = user.email();
        return email == null ? Optional.empty() : Optional.of(new Recipient(email, locale(user.attributes())));
    }

    private static Locale locale(@Nullable Map<String, List<String>> attributes) {
        List<String> values = attributes == null ? List.of() : attributes.getOrDefault("locale", List.of());
        return values.isEmpty() ? DEFAULT_LOCALE : Locale.forLanguageTag(values.getFirst());
    }
}
