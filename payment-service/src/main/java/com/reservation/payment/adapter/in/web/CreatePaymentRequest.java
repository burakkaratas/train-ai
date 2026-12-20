package com.reservation.payment.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Ödeme isteği (ADR-0047): bir rezervasyonun parasını al. Çağıran servis (booking) {@code Idempotency-Key} ile gelir;
 * yeniden denediğinde aynı anahtarı ve aynı gövdeyi gönderir.
 */
record CreatePaymentRequest(
        @Schema(description = "Ödenen rezervasyon") @NotNull UUID bookingId,

        @Schema(description = "Parayı ödeyen müşteri") @NotNull
        UUID customerId,

        @Schema(
                description = "Rezervasyonun sağlayıcısı (ADR-0057): etkinliğin sağlayıcısı ya da kaynağın sahibi;"
                        + " ödeme sağlayıcısı değil. step-05.15'ten önce açılmış rezervasyonda yok.")
        @Nullable
        UUID providerId,

        @Schema(description = "Alınacak tutar") @NotNull @Valid
        AmountRequest amount,

        @Schema(
                description = "Ödeme yöntemi. Sahte sağlayıcıda `card-declined` ve `card-insufficient`"
                        + " reddedilir, `card-unavailable` sağlayıcıya ulaşamaz; gerisi alınır.",
                example = "card")
        @NotNull
        @Pattern(regexp = "[a-z0-9-]{1,32}")
        String method) {}
