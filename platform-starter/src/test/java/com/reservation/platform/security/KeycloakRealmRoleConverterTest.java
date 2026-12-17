package com.reservation.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRealmRoleConverterTest {

    private final KeycloakRealmRoleConverter converter = new KeycloakRealmRoleConverter();

    @Test
    void knownRealmRolesBecomeRoleAuthorities() {
        Jwt jwt = token(Map.of("roles", List.of("PROVIDER", "default-roles-reservation", "offline_access")));

        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_PROVIDER");
    }

    @Test
    void missingOrMalformedClaimMeansNoRoles() {
        assertThat(converter.convert(token(null))).isEmpty();
        assertThat(converter.convert(token(Map.of("roles", "ADMIN")))).isEmpty();
    }

    @Test
    void authenticatedUserCarriesSubjectAndRoles() {
        UUID id = UUID.fromString("5f0c6b1e-8a7d-4c1b-9b4f-0d2a3c4e5f60");
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "RS256")
                .subject(id.toString())
                .claim("preferred_username", "ada")
                .claim("realm_access", Map.of("roles", List.of("ADMIN", "uma_authorization")))
                .build();

        AuthenticatedUser user = AuthenticatedUser.from(jwt);

        assertThat(user.id()).isEqualTo(id);
        assertThat(user.username()).isEqualTo("ada");
        assertThat(user.roles()).containsExactly(Roles.ADMIN);
        assertThat(user.isAdmin()).isTrue();
    }

    private static Jwt token(@Nullable Map<String, Object> realmAccess) {
        var builder = Jwt.withTokenValue("t")
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString());
        if (realmAccess != null) {
            builder.claim("realm_access", realmAccess);
        }
        return builder.build();
    }
}
