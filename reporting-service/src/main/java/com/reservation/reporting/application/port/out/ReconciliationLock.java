package com.reservation.reporting.application.port.out;

import java.time.LocalDate;

/**
 * Günlük mutabakatın kopyalar arası kilidi (ADR-0087): zamanlayıcı her kopyada bellekte (reporting'in veritabanı yok),
 * her kopya tetiklenir; günü ilk alan kopya karşılaştırır. Kilit alınamazsa (başka kopya aldı ya da kilit deposuna
 * ulaşılamıyor) o kopya atlar.
 */
public interface ReconciliationLock {

    /** Günün kilidini alır; başka bir kopya aldıysa ya da alınamadıysa {@code false}. */
    boolean acquire(LocalDate day);
}
