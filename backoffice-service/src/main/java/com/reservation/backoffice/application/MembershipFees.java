package com.reservation.backoffice.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Plan geliri (ADR-0107): alınan üyelik ücretleri. Rezervasyon geliri {@link Revenue}'de, ikisi toplanmaz. */
public record MembershipFees(List<Day> days, @Nullable Instant asOf) {

    public record Day(LocalDate day, String currency, BigDecimal amount, long payments) {}
}
