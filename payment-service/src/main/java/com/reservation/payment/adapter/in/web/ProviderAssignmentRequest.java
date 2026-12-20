package com.reservation.payment.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Eski ödemelerin sağlayıcısı (ADR-0057): booking, sağlayıcısı yazılmamış eski rezervasyonun sağlayıcısını
 * inventory'den alır, rezervasyonun ödemelerine bununla yazdırır.
 */
record ProviderAssignmentRequest(
        @Schema(description = "Rezervasyon: ödemeleri sağlayıcıyı alır") @NotNull
        UUID bookingId,

        @Schema(description = "Rezervasyonun sağlayıcısı (etkinliğin sağlayıcısı ya da kaynağın sahibi)") @NotNull
        UUID providerId) {}
