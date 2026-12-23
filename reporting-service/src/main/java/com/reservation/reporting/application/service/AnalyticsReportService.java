package com.reservation.reporting.application.service;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.reporting.application.port.in.AnalyticsReports;
import com.reservation.reporting.application.port.out.AnalyticsReadModel;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.EventOccupancy;
import com.reservation.reporting.domain.Funnel;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import com.reservation.reporting.domain.ResourceOccupancy;
import com.reservation.reporting.domain.RevenueReport;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Toplu raporlar (ADR-0083): hesap okuma modelinde; burada yalnızca bulunamayanın kuralı. */
@Service
class AnalyticsReportService implements AnalyticsReports {

    private final AnalyticsReadModel readModel;

    AnalyticsReportService(AnalyticsReadModel readModel) {
        this.readModel = readModel;
    }

    @Override
    public RevenueReport revenue(ReportScope scope, DayRange days) {
        return readModel.revenue(scope, days);
    }

    @Override
    public EventOccupancy eventOccupancy(ReportScope scope, UUID eventId) {
        return readModel
                .eventOccupancy(scope, eventId)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "RPT-BUS-0002", eventId));
    }

    @Override
    public ResourceOccupancy resourceOccupancy(ReportScope scope, UUID resourceId, ReportPeriod period) {
        return readModel.resourceOccupancy(scope, resourceId, period);
    }

    @Override
    public Funnel funnel(ReportScope scope, DayRange days) {
        return readModel.funnel(scope, days);
    }
}
