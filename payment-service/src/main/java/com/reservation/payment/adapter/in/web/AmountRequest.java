package com.reservation.payment.adapter.in.web;

import com.reservation.payment.domain.Money;
import com.reservation.platform.error.ValidationException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/** Alınacak tutar ve ISO 4217 para birimi. Tutarı çağıran bilir (booking, inventory'nin teklifinden). */
record AmountRequest(
        @Schema(example = "750.00") @NotNull @Positive @Digits(integer = 10, fraction = 2)
        BigDecimal amount,

        @Schema(example = "TRY") @NotNull @Pattern(regexp = "[A-Z]{3}")
        String currency) {

    /** Biçimi doğru ama ISO 4217'de olmayan para birimi ({@code ZZZ}): 400 ({@code PAY-VAL-0001}). */
    Money money() {
        try {
            return Money.of(amount, currency);
        } catch (IllegalArgumentException unknown) {
            throw new ValidationException("PAY-VAL-0001", currency);
        }
    }
}
