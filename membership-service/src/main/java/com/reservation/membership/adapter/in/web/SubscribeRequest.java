package com.reservation.membership.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/** {@code POST /api/v1/memberships} gövdesi. Ücreti müşteri söylemez: gördüğü sürümünkidir. */
record SubscribeRequest(
        @NotNull UUID planId,

        @Schema(
                description =
                        "Müşterinin gördüğü sürüm (`current.number`). Plan bu arada değiştiyse 409: görmediği ücret"
                                + " alınmaz.",
                example = "1")
        @NotNull
        @Min(1)
        Integer planVersion,

        @Schema(description = PaymentMethodRequest.METHOD, example = "card")
        @NotNull
        @Pattern(regexp = "[a-z0-9-]{1,32}")
        String paymentMethod) {}
