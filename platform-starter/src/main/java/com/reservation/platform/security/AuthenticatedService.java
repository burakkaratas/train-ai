package com.reservation.platform.security;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Doğrulanmış token'daki çağıran servis (ADR-0041). Servis uç noktası ({@code @PreAuthorize("hasRole('SERVICE')")})
 * onu parametre olarak alır; kimin çağırdığına göre karar verebilir ("onayı yalnızca booking-service verir").
 *
 * <p>Rolü burası denetlemez, {@code @PreAuthorize} denetler. Spring parametreleri yetki denetiminden <b>önce</b> çözer:
 * burada rol arayıp exception atınca, kullanıcı token'ıyla gelen istek 403 yerine 500 alıyordu ({@code ServiceCallIT}).
 *
 * @param clientId Keycloak'taki istemcinin adı ({@code azp}), servisin {@code spring.application.name}'i
 */
public record AuthenticatedService(String clientId) {

    public static AuthenticatedService from(Jwt jwt) {
        String clientId = jwt.getClaimAsString("azp");
        if (clientId == null) {
            throw new SystemException(PlatformErrorCodes.IDENTITY_UNREADABLE, null, "token has no azp claim");
        }
        return new AuthenticatedService(clientId);
    }
}
