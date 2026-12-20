package com.reservation.booking.adapter.out.inventory;

import com.reservation.platform.client.ServiceClients;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * inventory-service'in teklif (ADR-0046) ve satış (ADR-0042, ADR-0047) uç noktaları, tek etkinlik ve tek kaynak
 * (ADR-0057: eski rezervasyonların sağlayıcısı), HTTP Interface ile (ADR-0041). Adres
 * {@code spring.http.serviceclient.inventory.base-url}; token, zaman aşımı ve hata çevirisi platformdan.
 */
@HttpExchange("/api/v1")
@ClientRegistrationId(ServiceClients.REGISTRATION_ID)
interface InventoryClient {

    @GetExchange("/events/{eventId}/holds/{holdId}")
    Quote slotHold(@PathVariable UUID eventId, @PathVariable UUID holdId, @RequestParam UUID holderId);

    @GetExchange("/events/{eventId}/sections/{section}/holds/{holdId}")
    Quote quantityHold(
            @PathVariable UUID eventId,
            @PathVariable String section,
            @PathVariable UUID holdId,
            @RequestParam UUID holderId);

    @GetExchange("/resources/{resourceId}/holds/{holdId}")
    Quote rangeHold(@PathVariable UUID resourceId, @PathVariable UUID holdId, @RequestParam UUID holderId);

    /** Tek etkinlik (ADR-0057): yalnızca sağlayıcısı okunur. */
    @GetExchange("/events/{eventId}")
    Event event(@PathVariable UUID eventId);

    /** Tek kaynak (ADR-0057): yalnızca sahibi okunur. */
    @GetExchange("/resources/{resourceId}")
    Resource resource(@PathVariable UUID resourceId);

    @PostExchange("/events/{eventId}/holds/{holdId}/confirm")
    Sale confirmSlotHold(@PathVariable UUID eventId, @PathVariable UUID holdId, @RequestBody Confirmation body);

    @PostExchange("/events/{eventId}/sections/{section}/holds/{holdId}/confirm")
    Sale confirmQuantityHold(
            @PathVariable UUID eventId,
            @PathVariable String section,
            @PathVariable UUID holdId,
            @RequestBody Confirmation body);

    @PostExchange("/resources/{resourceId}/holds/{holdId}/confirm")
    Sale confirmRangeHold(@PathVariable UUID resourceId, @PathVariable UUID holdId, @RequestBody Confirmation body);

    /** inventory'nin {@code ConfirmHoldRequest}'i: kimin adına satıldığı. */
    record Confirmation(UUID holderId) {}

    /** inventory'nin satış yanıtlarının (slot, adet, aralık) ortak alanları; booking yalnızca satıldığını bilir. */
    record Sale(UUID holdId, Price price, Instant soldAt) {}

    /** inventory'nin {@code HoldQuoteResponse}'u; yalnızca booking'in kullandığı alanlar. */
    record Quote(UUID holdId, UUID holderId, @Nullable UUID providerId, Price price, Instant expiresAt) {}

    /** inventory'nin {@code EventResponse}'u; yalnızca sağlayıcı. */
    record Event(UUID id, UUID providerId) {}

    /** inventory'nin {@code ResourceResponse}'u; yalnızca sahibi. */
    record Resource(UUID id, UUID ownerId) {}

    record Price(BigDecimal amount, String currency) {}
}
