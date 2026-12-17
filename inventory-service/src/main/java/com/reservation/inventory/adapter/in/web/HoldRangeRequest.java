package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.TimeRange;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Aralık tutma isteği (ADR-0037): {@code [from, to)}. Adıma hizalama ve süre kuralı domain'de ({@code RentalTerms});
 * burada yalnızca biçim.
 */
record HoldRangeRequest(
        @Schema(example = "2027-01-15T14:00:00Z") @NotNull Instant from,
        @Schema(example = "2027-01-15T16:00:00Z") @NotNull Instant to) {

    /** {@code to}, {@code from}'dan sonra değilse 400 ({@code INV-VAL-0024}). */
    TimeRange range() {
        return new TimeRange(from, to);
    }
}
