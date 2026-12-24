package com.reservation.backoffice.application.port.out;

import com.reservation.backoffice.application.Reconciliation;
import com.reservation.backoffice.application.Revenue;
import java.time.LocalDate;

/** Okuma modelinin raporları (reporting-service, ADR-0078): yönetici bütün sağlayıcıları görür. */
public interface Reports {

    /** Gün ve para birimi başına net gelir, [from, to). */
    Revenue revenue(LocalDate from, LocalDate to);

    /** Bir günün okuma modelini sahipleriyle karşılaştırır (ADR-0087). */
    Reconciliation reconcile(LocalDate day);
}
