package com.reservation.platform.security;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Girişteki kullanıcının rolleri (ADR-0089): servislerin token'dan okuduğu roller, aynı yerden. Keycloak realm rollerini
 * access token'ın {@code realm_access.roles}'unda taşır, ID token'da taşımaz. Access token servislerin
 * {@link JwtDecoder}'ıyla çözülür: imza, issuer ve {@code aud} ({@code reservation-api}) denetlenir. Kullanıcının
 * token'ı API'ye girmiyorsa (istemcide audience eşleyicisi yoksa) giriş de olmaz; yanlış yapılandırma girişte görünür,
 * ilk API çağrısında değil.
 */
final class KeycloakOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final OidcUserService delegate = new OidcUserService();
    private final KeycloakRealmRoleConverter roles = new KeycloakRealmRoleConverter();
    private final JwtDecoder accessTokens;

    KeycloakOidcUserService(JwtDecoder accessTokens) {
        this.accessTokens = accessTokens;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcUser user = delegate.loadUser(request);
        var authorities =
                roles.convert(accessTokens.decode(request.getAccessToken().getTokenValue()));
        return new DefaultOidcUser(authorities, user.getIdToken(), user.getUserInfo(), IdTokenClaimNames.SUB);
    }
}
