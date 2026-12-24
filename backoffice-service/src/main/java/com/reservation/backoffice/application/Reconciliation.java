package com.reservation.backoffice.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Bir günün mutabakatı (ADR-0087): kaynak başına okuma modeli sahibiyle aynı mı, değilse farklar. */
public record Reconciliation(LocalDate day, List<Source> sources) {

    public record Source(String source, boolean matches, List<Difference> differences) {}

    public record Difference(
            String status,
            String currency,
            long ownerCount,
            long readModelCount,
            BigDecimal ownerAmount,
            BigDecimal readModelAmount) {}
}
