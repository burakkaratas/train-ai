package com.reservation.booking.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Ödeme isteği (ADR-0047). Tutarı müşteri söylemez: rezervasyonun fiyatıdır (inventory'nin teklifi).
 *
 * @param paymentMethod ödeme yöntemi; payment'a olduğu gibi gider
 */
record PayBookingRequest(
        @Schema(
                description = "Ödeme yöntemi. Sahte sağlayıcıda `card-declined` ve `card-insufficient`"
                        + " reddedilir, `card-unavailable` sağlayıcıya ulaşamaz; gerisi alınır.",
                example = "card")
        @NotNull
        @Pattern(regexp = "[a-z0-9-]{1,32}")
        String paymentMethod) {}
