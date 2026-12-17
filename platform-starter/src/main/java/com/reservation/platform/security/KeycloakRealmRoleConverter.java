package com.reservation.platform.security;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Keycloak'ın rollerini Spring Security yetkilerine çevirir (ADR-0014).
 *
 * <p>Spring varsayılan olarak yetkileri {@code scope} claim'inden okur ({@code SCOPE_profile} gibi). Keycloak realm
 * rollerini standart olmayan, iç içe bir claim'de taşır:
 *
 * <pre>{@code
 * "realm_access": { "roles": ["PROVIDER", "default-roles-reservation", "offline_access"] }
 * }</pre>
 *
 * <p>Sadece bilinen roller ({@link Roles}) yetkiye dönüşür: Keycloak'ın kendi iç rolleri
 * ({@code default-roles-reservation}, {@code offline_access}) uygulamaya sızmaz.
 */
public final class KeycloakRealmRoleConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private static final List<String> KNOWN_ROLES = List.of(Roles.CUSTOMER, Roles.PROVIDER, Roles.ADMIN);

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        return knownRealmRoles(jwt).stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toList();
    }

    /** {@code realm_access.roles} içindeki bilinen roller; claim yoksa veya biçimi beklenmedikse boş liste. */
    static List<String> knownRealmRoles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(KNOWN_ROLES::contains)
                .toList();
    }
}
