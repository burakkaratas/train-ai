package com.reservation.reporting.application.port.in;

import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.MembershipReport;
import com.reservation.reporting.domain.MembershipRevenue;
import com.reservation.reporting.domain.ReportScope;

/** Üyelik raporları (ADR-0107); her biri kapsamla başlar (ADR-0081). */
public interface MembershipReports {

    /** Plan başına üye sayıları ve ayrılma. */
    MembershipReport members(ReportScope scope, DayRange days);

    /** Günlük plan geliri; rezervasyon gelirinden ayrı. */
    MembershipRevenue revenue(ReportScope scope, DayRange days);
}
