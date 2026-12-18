package com.reservation.payment.adapter.in.web;

import com.reservation.payment.domain.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

/** Tutar ve ISO 4217 para birimi. Tutar JSON'da sayı, kuruşuyla: {@code 750.00}. */
record AmountResponse(
        @Schema(example = "750.00") BigDecimal amount,
        @Schema(example = "TRY") String currency) {

    static AmountResponse from(Money money) {
        return new AmountResponse(money.amount(), money.currency().getCurrencyCode());
    }
}
