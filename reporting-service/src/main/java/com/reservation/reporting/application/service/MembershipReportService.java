package com.reservation.reporting.application.service;

import com.reservation.reporting.application.port.in.MembershipReports;
import com.reservation.reporting.application.port.out.MembershipReadModel;
import com.reservation.reporting.application.port.out.ReportCache;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.MembershipReport;
import com.reservation.reporting.domain.MembershipRevenue;
import com.reservation.reporting.domain.ReportScope;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Üyelik raporları (ADR-0107): hesap okuma modelinde, önbellek öteki raporlarınki gibi (ADR-0085). */
@Service
class MembershipReportService implements MembershipReports {

    private final MembershipReadModel readModel;
    private final ReportCache cache;

    MembershipReportService(MembershipReadModel readModel, ReportCache cache) {
        this.readModel = readModel;
        this.cache = cache;
    }

    @Override
    public MembershipReport members(ReportScope scope, DayRange days) {
        return cache.get(
                scope, "memberships", days(days), MembershipReport.class, () -> readModel.members(scope, days));
    }

    @Override
    public MembershipRevenue revenue(ReportScope scope, DayRange days) {
        return cache.get(
                scope, "membership-revenue", days(days), MembershipRevenue.class, () -> readModel.revenue(scope, days));
    }

    private static Map<String, @Nullable Object> days(DayRange days) {
        return Map.of("from", days.from(), "to", days.to());
    }
}
