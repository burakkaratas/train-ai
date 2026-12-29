package com.reservation.membership.adapter.in.web;

import com.reservation.membership.domain.Money;
import com.reservation.membership.domain.PlanTerms;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * Bir sürümün koşulları: {@code POST /api/v1/plans/{id}/versions} gövdesi ve yeni planın {@code terms} alanı.
 *
 * <p>Burada yalnızca zorunlu alanlar denetlenir; aralıklar domain'in kuralı ({@link PlanTerms}).
 */
record PlanTermsRequest(
        @Schema(description = "Dönemlik ücret, sıfırdan büyük", example = "149.90") @NotNull
        BigDecimal amount,

        @Schema(description = "ISO 4217", example = "TRY") @NotNull
        String currency,

        @Schema(description = "Dönem, ay (1-12)", example = "1") @NotNull
        Integer periodMonths,

        @Schema(description = "Rezervasyonda indirim, yüzde (0-99); yoksa 0", example = "10") @Nullable
        Integer discountPercent,

        @Schema(description = "Genel satıştan kaç saat önce (0-720); yoksa 0", example = "24") @Nullable
        Integer earlyAccessHours,

        @Schema(description = "Aynı anda en çok açık tutma (1-100); yoksa sistemin taban sınırı", example = "5")
        @Nullable
        Integer maxOpenHolds) {

    PlanTerms toDomain() {
        return new PlanTerms(
                Money.of(amount, currency),
                periodMonths,
                discountPercent == null ? 0 : discountPercent,
                earlyAccessHours == null ? 0 : earlyAccessHours,
                maxOpenHolds);
    }
}
