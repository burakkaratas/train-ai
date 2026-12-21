package com.reservation.platform.security;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Doğrulanmış token'daki kullanıcı (ADR-0014). Controller metoduna parametre olarak yazılır, Spring doldurur:
 *
 * <pre>{@code
 * EventResponse cancel(@PathVariable UUID id, AuthenticatedUser user) { ... }
 * }</pre>
 *
 * <p>Servisler {@code Jwt} sınıfını ve claim adlarını bilmez; kimliği bu küçük kayıttan okur. Controller onu domain'in
 * kendi kavramına çevirir (inventory-service'te {@code Requester}): domain Spring Security'ye bağlanmaz.
 *
 * @param id Keycloak'ın kullanıcıya verdiği değişmez kimlik ({@code sub}); kullanıcı adı değişse de değişmez
 * @param username yalnızca görüntüleme ve log için ({@code preferred_username}); kimlik olarak kullanılmaz
 * @param roles token'daki bilinen roller, hiyerarşi uygulanmadan ({@link Roles})
 * @param email bildirimin adresi ({@code email}, Keycloak'ın {@code email} kapsamı); yoksa {@code null}. Kişisel veri:
 *     loga yazılmaz (ADR-0072)
 * @param locale kullanıcının dili ({@code locale}, BCP 47: {@code tr}, {@code en}); Keycloak kullanıcının seçtiği dili
 *     yazar, seçmediyse {@code null}
 */
public record AuthenticatedUser(
        UUID id,
        String username,
        Set<String> roles,
        @Nullable String email,
        @Nullable String locale) {

    public AuthenticatedUser {
        roles = Set.copyOf(roles);
    }

    /** E-postası ve dili bilinmeyen kullanıcı (testler, servis hesabı olmayan eski token'lar). */
    public AuthenticatedUser(UUID id, String username, Set<String> roles) {
        this(id, username, roles, null, null);
    }

    public static AuthenticatedUser from(Jwt jwt) {
        String subject = jwt.getSubject();
        if (subject == null) {
            throw new SystemException(PlatformErrorCodes.IDENTITY_UNREADABLE, null, "token has no sub claim");
        }
        String username = jwt.getClaimAsString("preferred_username");
        return new AuthenticatedUser(
                UUID.fromString(subject),
                username == null ? subject : username,
                Set.copyOf(KeycloakRealmRoleConverter.knownRealmRoles(jwt)),
                jwt.getClaimAsString("email"),
                jwt.getClaimAsString("locale"));
    }

    /** Sahiplik kuralından muaf mı? Uç noktaya kimin girebileceğini değil, kaynak üzerindeki yetkiyi belirler. */
    public boolean isAdmin() {
        return roles.contains(Roles.ADMIN);
    }
}
