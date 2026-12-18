package com.reservation.platform.client;

/**
 * Servisler arası çağrının ortak adları (ADR-0041). Bir servis başka bir servisi bir HTTP Interface ile çağırır:
 *
 * <pre>{@code
 * @HttpExchange("/api/v1/events")
 * @ClientRegistrationId(ServiceClients.REGISTRATION_ID)
 * interface InventoryClient {
 *     @PostExchange("/{eventId}/holds/{holdId}/confirm")
 *     ConfirmedHold confirm(@PathVariable UUID eventId, @PathVariable UUID holdId);
 * }
 *
 * @ImportHttpServices(group = "inventory", types = InventoryClient.class)
 * }</pre>
 *
 * <p>Adres {@code spring.http.serviceclient.inventory.base-url}; token, zaman aşımı ve hata çevirisi platformdan gelir.
 */
public final class ServiceClients {

    /**
     * Servisin kendi kimliği: Keycloak'ta servisin adıyla bir istemci, client credentials (ADR-0041). Ayarları
     * {@link ServiceClientDefaultsEnvironmentPostProcessor} yazar.
     */
    public static final String REGISTRATION_ID = "reservation-service";

    private ServiceClients() {}
}
