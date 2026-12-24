package com.reservation.platform.security;

/**
 * Tarayıcıyla giriş yapılan uygulamanın ortak adları (ADR-0089). Varsayılan güvenlik modu resource server'dır: her istek
 * Bearer token taşır, oturum yoktur (ADR-0013). {@code reservation.security.mode=login} olan uygulama (backoffice) ise
 * kullanıcıyı Keycloak'a yönlendirir (Authorization Code, gizli istemci), token'ları sunucudaki oturumda tutar ve
 * çağırdığı API'ye kullanıcının token'ını taşır (token relay). Tarayıcı yalnızca oturum çerezini görür.
 *
 * <pre>{@code
 * @HttpExchange("/api/v1/reports")
 * @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)
 * interface ReportsClient { ... }
 * }</pre>
 */
public final class ReservationLogin {

    /** Güvenlik modunun ayarı: {@code resource-server} (varsayılan) ya da {@value #MODE}. */
    public static final String MODE_PROPERTY = "reservation.security.mode";

    /** Tarayıcı girişi. */
    public static final String MODE = "login";

    /**
     * Kullanıcının kendi kimliği: Keycloak'ta uygulamanın gizli istemcisi, Authorization Code. Ayarları
     * {@link LoginDefaultsEnvironmentPostProcessor} yazar; uygulama yalnızca {@code client-id}'yi verir.
     */
    public static final String REGISTRATION_ID = "reservation-user";

    /** Girişi başlatan adres: Spring Security buradan Keycloak'a yönlendirir. */
    public static final String LOGIN_PAGE = "/oauth2/authorization/" + REGISTRATION_ID;

    private ReservationLogin() {}
}
