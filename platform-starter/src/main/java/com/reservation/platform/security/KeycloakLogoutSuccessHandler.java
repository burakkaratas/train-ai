package com.reservation.platform.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Çıkış Keycloak'ta da (ADR-0089, OpenID Connect RP-Initiated Logout): yalnızca uygulamanın oturumu kapansaydı Keycloak'ın
 * oturumu açık kalır, bir sonraki girişte parola sorulmadan aynı kullanıcı dönerdi. Tarayıcı Keycloak'ın çıkış adresine
 * gider, oradan uygulamanın köküne döner. Spring'in {@code OidcClientInitiatedLogoutSuccessHandler}'ı çıkış adresini
 * keşif belgesinden okur; burada keşif yok ({@link LoginDefaultsEnvironmentPostProcessor}), adres issuer'dan türer.
 */
final class KeycloakLogoutSuccessHandler implements LogoutSuccessHandler {

    private final String endSession;
    private final String clientId;

    KeycloakLogoutSuccessHandler(String issuer, String clientId) {
        this.endSession = issuer + "/protocol/openid-connect/logout";
        this.clientId = clientId;
    }

    @Override
    public void onLogoutSuccess(
            HttpServletRequest request, HttpServletResponse response, @Nullable Authentication authentication)
            throws IOException {
        String home = ServletUriComponentsBuilder.fromContextPath(request)
                .path("/")
                .build()
                .toUriString();
        var target = UriComponentsBuilder.fromUriString(endSession)
                .queryParam("client_id", clientId)
                .queryParam("post_logout_redirect_uri", home);
        if (authentication != null && authentication.getPrincipal() instanceof OidcUser user) {
            target.queryParam("id_token_hint", user.getIdToken().getTokenValue());
        }
        response.sendRedirect(target.encode().build().toUriString());
    }
}
