package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.MembershipReport;
import com.reservation.reporting.domain.MembershipRevenue;
import com.reservation.reporting.domain.ReportScope;

/** Üyelik raporlarının okuma modeli (ADR-0107); kapsam {@code provider_id} süzgecine çevrilir (ADR-0081). */
public interface MembershipReadModel {

    MembershipReport members(ReportScope scope, DayRange days);

    MembershipRevenue revenue(ReportScope scope, DayRange days);
}
