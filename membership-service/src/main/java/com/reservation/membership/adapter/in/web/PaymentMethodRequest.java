package com.reservation.membership.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** {@code POST /api/v1/memberships/{id}/payment} gövdesi: reddedilen ödemenin yeni yöntemi. */
record PaymentMethodRequest(
        @Schema(description = METHOD, example = "card") @NotNull @Pattern(regexp = "[a-z0-9-]{1,32}")
        String paymentMethod) {

    static final String METHOD = "Ödeme yöntemi. Sahte sağlayıcıda `card-declined` ve `card-insufficient` reddedilir,"
            + " `card-unavailable` sağlayıcıya ulaşamaz; gerisi alınır.";
}
