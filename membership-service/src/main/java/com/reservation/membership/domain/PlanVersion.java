package com.reservation.membership.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Planın yayınlanmış bir sürümü. Değişmez: üye, dönem sonuna kadar üye olduğu sürümün koşullarında kalır (ADR-0101).
 *
 * @param number 1'den başlar, her yeni sürümde bir artar; yürürlükteki sürüm en büyük numara
 */
public record PlanVersion(int number, PlanTerms terms, Instant publishedAt) {

    static final int FIRST = 1;

    public PlanVersion {
        Objects.requireNonNull(terms, "terms");
        Objects.requireNonNull(publishedAt, "publishedAt");
    }
}
