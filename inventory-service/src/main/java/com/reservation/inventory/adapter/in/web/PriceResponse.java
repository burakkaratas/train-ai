package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

/** Fiyat: tutar ve ISO 4217 para birimi. Tutar JSON'da sayı, kuruşuyla: {@code 750.00}. */
record PriceResponse(
        @Schema(example = "750.00") BigDecimal amount,
        @Schema(example = "TRY") String currency) {

    static PriceResponse from(Money money) {
        return new PriceResponse(money.amount(), money.currency().getCurrencyCode());
    }
}
