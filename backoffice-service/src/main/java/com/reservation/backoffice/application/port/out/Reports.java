package com.reservation.backoffice.application.port.out;

import com.reservation.backoffice.application.MembershipFees;
import com.reservation.backoffice.application.MembershipSummary;
import com.reservation.backoffice.application.Reconciliation;
import com.reservation.backoffice.application.Revenue;
import java.time.LocalDate;

/** Okuma modelinin raporları (reporting-service, ADR-0078): yönetici bütün sağlayıcıları görür. */
public interface Reports {

    /** Gün ve para birimi başına net gelir, [from, to). */
    Revenue revenue(LocalDate from, LocalDate to);

    /** Üye sayıları, toplam ve plan başına; katılan ve ayrılan [from, to) aralığında (ADR-0107). */
    MembershipSummary memberships(LocalDate from, LocalDate to);

    /** Gün ve para birimi başına alınan üyelik ücretleri, [from, to). */
    MembershipFees membershipFees(LocalDate from, LocalDate to);

    /** Bir günün okuma modelini sahipleriyle karşılaştırır (ADR-0087). */
    Reconciliation reconcile(LocalDate day);
}
