package com.reservation.booking.adapter.out.inventory;

import com.reservation.platform.client.ServiceClients;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * inventory-service'in teklif uç noktaları (ADR-0046), tek etkinlik ve tek kaynak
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

    /** inventory'nin {@code HoldQuoteResponse}'u; yalnızca booking'in kullandığı alanlar. */
    record Quote(
            UUID holdId,
            UUID holderId,
            UUID providerId,
            Price price,
            Instant expiresAt,
            @Nullable List<Slot> slots,
            @Nullable Integer quantity,
            @Nullable Instant from,
            @Nullable Instant to) {}

    record Slot(String section, String row, int number) {}

    record Price(BigDecimal amount, String currency) {}
}
