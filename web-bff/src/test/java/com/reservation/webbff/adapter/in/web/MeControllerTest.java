package com.reservation.webbff.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

/** Kimlik yanıtı (ADR-0095): ad profilden, roller hiyerarşi açılarak, dil Keycloak'ın {@code locale} claim'inden. */
class MeControllerTest {

    private final MeController controller = new MeController(RoleHierarchyImpl.withDefaultRolePrefix()
            .role("ADMIN")
            .implies("PROVIDER")
            .role("PROVIDER")
            .implies("CUSTOMER")
            .build());

    @Test
    void nameRolesAndLocaleComeFromTheOidcUser() {
        var user = oidcUser(
                Map.of("sub", "u1", "name", "Orhan Demir", "preferred_username", "orhan", "locale", "tr"), "PROVIDER");

        MeResponse me = controller.me(new OAuth2AuthenticationToken(user, user.getAuthorities(), "reservation-user"));

        assertThat(me).isEqualTo(new MeResponse("Orhan Demir", List.of("CUSTOMER", "PROVIDER"), "tr"));
    }

    @Test
    void usernameWhenTheProfileHasNoName() {
        var user = oidcUser(Map.of("sub", "u2", "preferred_username", "ayse"), "CUSTOMER");

        MeResponse me = controller.me(new OAuth2AuthenticationToken(user, user.getAuthorities(), "reservation-user"));

        assertThat(me.name()).isEqualTo("ayse");
        assertThat(me.locale()).isNull();
    }

    @Test
    void blankNameFallsToTheUsernameAndMissingUsernameToTheSubject() {
        var blankName = oidcUser(Map.of("sub", "u3", "name", " ", "preferred_username", "john"), "CUSTOMER");
        var noUsername = oidcUser(Map.of("sub", "u4"), "CUSTOMER");

        assertThat(controller
                        .me(new OAuth2AuthenticationToken(blankName, blankName.getAuthorities(), "reservation-user"))
                        .name())
                .isEqualTo("john");
        assertThat(controller
                        .me(new OAuth2AuthenticationToken(noUsername, noUsername.getAuthorities(), "reservation-user"))
                        .name())
                .isEqualTo("u4");
    }

    @Test
    void otherPrincipalsFallBackToTheAuthenticationName() {
        var authentication = new TestingAuthenticationToken("svc", "n/a", "ROLE_ADMIN", "SCOPE_openid");

        MeResponse me = controller.me(authentication);

        assertThat(me).isEqualTo(new MeResponse("svc", List.of("ADMIN", "CUSTOMER", "PROVIDER"), null));
    }

    private static DefaultOidcUser oidcUser(Map<String, Object> claims, String role) {
        var idToken = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60), claims);
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_" + role)), idToken, "sub");
    }
}
