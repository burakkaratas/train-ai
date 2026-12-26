package com.reservation.webbff.adapter.in.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Kimlik (ADR-0095): tarayıcı token'ı görmez, kullanıcının adını ve rollerini buradan okur. Dil kullanıcının Keycloak
 * profilinden; arayüz onu yoksa tarayıcının diline düşer (ADR-0017'deki sıra). Roller hiyerarşi açılarak verilir
 * ({@code ADMIN > PROVIDER > CUSTOMER}, ADR-0014): sağlayıcı paneli yöneticiyi de içeri alır.
 */
@RestController
@RequestMapping("/api/me")
@Tag(name = "Kimlik", description = "Giriş yapmış kullanıcı (web-bff'in kendi ucu)")
class MeController {

    private static final String ROLE_PREFIX = "ROLE_";

    private final RoleHierarchy roleHierarchy;

    MeController(RoleHierarchy roleHierarchy) {
        this.roleHierarchy = roleHierarchy;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(operationId = "me", summary = "Giriş yapmış kullanıcının adı, etkin rolleri ve dili")
    MeResponse me(Authentication authentication) {
        List<String> roles = roleHierarchy.getReachableGrantedAuthorities(authentication.getAuthorities()).stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith(ROLE_PREFIX))
                .map(authority -> authority.substring(ROLE_PREFIX.length()))
                .sorted()
                .toList();
        if (authentication.getPrincipal() instanceof OidcUser user) {
            return new MeResponse(displayName(user), roles, user.getClaimAsString("locale"));
        }
        return new MeResponse(authentication.getName(), roles, null);
    }

    /** Tam ad varsa o, yoksa kullanıcı adı; ikisi de yoksa Spring Security'nin özne adı. */
    private static String displayName(OidcUser user) {
        String name = user.getFullName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        String username = user.getPreferredUsername();
        return username != null ? username : user.getName();
    }
}
