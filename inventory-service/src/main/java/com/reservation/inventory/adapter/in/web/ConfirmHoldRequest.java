package com.reservation.inventory.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Satış onayı (ADR-0042). Servis kimin adına sattığını söyler; inventory tutanla karşılaştırır. Booking'in bir hatası
 * başkasının tutmasını satamaz.
 *
 * @param holderId müşteri: tutmayı yapan kullanıcı (onun token'ındaki {@code sub})
 */
record ConfirmHoldRequest(
        @Schema(description = "Tutmayı yapan müşteri", example = "11111111-1111-4111-8111-111111111111") @NotNull
        UUID holderId) {}
