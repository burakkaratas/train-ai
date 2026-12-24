package com.reservation.backoffice.adapter.in.ui;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.test.context.support.WithSecurityContext;
import org.springframework.security.test.context.support.WithSecurityContextFactory;

/**
 * Oturum, giriş sonrası oluşanla aynı biçimde: {@code OAuth2AuthenticationToken} içinde bir OIDC kullanıcısı, ROLE_ADMIN
 * ile (rolleri giriş modunda access token verir, ADR-0089). {@code @WithMockUser}'ın {@code User}'ı üst çubuğun
 * okuduğu {@code preferred_username}'i taşımaz.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@WithSecurityContext(factory = WithOidcAdmin.Factory.class)
@interface WithOidcAdmin {

    /** Kullanıcı adı ({@code preferred_username}). */
    String value() default "ada";

    /** Testin güvenlik bağlamını kurar. */
    final class Factory implements WithSecurityContextFactory<WithOidcAdmin> {

        @Override
        public SecurityContext createSecurityContext(WithOidcAdmin admin) {
            var issued = Instant.parse("2026-12-24T09:00:00Z");
            var token = new OidcIdToken(
                    "id-token",
                    issued,
                    issued.plusSeconds(300),
                    Map.of("sub", "b1c2d3e4-0000-4000-8000-000000000001", "preferred_username", admin.value()));
            var authorities = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"));
            var user = new DefaultOidcUser(authorities, token, "sub");
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new OAuth2AuthenticationToken(user, authorities, "reservation-user"));
            return context;
        }
    }
}
