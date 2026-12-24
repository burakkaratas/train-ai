package com.reservation.reporting.adapter.in.web;

import com.reservation.reporting.domain.Reconciliation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/** Bir günün mutabakatı (ADR-0087): kaynak başına uyuşup uyuşmadığı ve uyuşmayan gruplar. */
record ReconciliationResponse(
        @Schema(example = "2026-12-23") LocalDate day, List<Source> sources) {

    static ReconciliationResponse from(LocalDate day, List<Reconciliation> results) {
        return new ReconciliationResponse(
                day,
                results.stream()
                        .map(result -> new Source(
                                result.source().name().toLowerCase(Locale.ROOT),
                                result.matches(),
                                result.differences().stream()
                                        .map(difference -> new Difference(
                                                difference.status(),
                                                difference.currency(),
                                                difference.ownerCount(),
                                                difference.readModelCount(),
                                                difference.ownerAmount(),
                                                difference.readModelAmount()))
                                        .toList()))
                        .toList());
    }

    /** Bir kaynağın sonucu. */
    record Source(
            @Schema(
                    example = "booking",
                    allowableValues = {"booking", "payment"})
            String source,

            @Schema(example = "true") boolean matches,
            List<Difference> differences) {}

    /** Uyuşmayan bir durum ve para birimi grubu: sahibin ve okuma modelinin sayısı ve tutarı. */
    record Difference(
            @Schema(example = "CONFIRMED") String status,
            @Schema(example = "TRY") String currency,
            @Schema(example = "42") long ownerCount,
            @Schema(example = "41") long readModelCount,
            @Schema(example = "31500.00") BigDecimal ownerAmount,
            @Schema(example = "30750.00") BigDecimal readModelAmount) {}
}
