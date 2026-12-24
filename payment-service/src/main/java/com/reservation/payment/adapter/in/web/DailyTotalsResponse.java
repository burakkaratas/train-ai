package com.reservation.payment.adapter.in.web;

import com.reservation.payment.domain.StatusTotal;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Son değişikliği günde (UTC) olan sonuçlanmış ödemelerin durum ve para birimi başına sayısı ve tutar toplamı
 * (ADR-0087): okuma modelinin mutabakatı bunu ClickHouse'takiyle karşılaştırır. Kayıt kimliği ve kişisel veri yok.
 */
record DailyTotalsResponse(@Schema(example = "2026-12-23") LocalDate day, List<Total> totals) {

    static DailyTotalsResponse from(LocalDate day, List<StatusTotal> totals) {
        return new DailyTotalsResponse(
                day,
                totals.stream()
                        .map(total -> new Total(total.status().name(), total.currency(), total.count(), total.amount()))
                        .toList());
    }

    /** Bir durumun bir para birimindeki toplamı. */
    record Total(
            @Schema(example = "CAPTURED") String status,
            @Schema(example = "TRY") String currency,
            @Schema(example = "42") long count,
            @Schema(example = "31500.00") BigDecimal amount) {}
}
