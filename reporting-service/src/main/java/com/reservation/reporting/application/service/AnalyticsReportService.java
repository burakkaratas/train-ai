package com.reservation.reporting.application.service;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.reporting.application.port.in.AnalyticsReports;
import com.reservation.reporting.application.port.out.AnalyticsReadModel;
import com.reservation.reporting.application.port.out.ReportCache;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.EventOccupancy;
import com.reservation.reporting.domain.Funnel;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import com.reservation.reporting.domain.ResourceOccupancy;
import com.reservation.reporting.domain.RevenueReport;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Toplu raporlar (ADR-0083): hesap okuma modelinde; burada bulunamayanın kuralı ve önbellek (ADR-0085). Bulunamayan
 * etkinlik saklanmaz: hata önbelleğe girmez.
 */
@Service
class AnalyticsReportService implements AnalyticsReports {

    private final AnalyticsReadModel readModel;
    private final ReportCache cache;

    AnalyticsReportService(AnalyticsReadModel readModel, ReportCache cache) {
        this.readModel = readModel;
        this.cache = cache;
    }

    @Override
    public RevenueReport revenue(ReportScope scope, DayRange days) {
        return cache.get(scope, "revenue", days(days), RevenueReport.class, () -> readModel.revenue(scope, days));
    }

    @Override
    public EventOccupancy eventOccupancy(ReportScope scope, UUID eventId) {
        return cache.get(
                scope,
                "occupancy-event",
                Map.of("event", eventId),
                EventOccupancy.class,
                () -> readModel
                        .eventOccupancy(scope, eventId)
                        .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "RPT-BUS-0002", eventId)));
    }

    @Override
    public ResourceOccupancy resourceOccupancy(ReportScope scope, UUID resourceId, ReportPeriod period) {
        return cache.get(
                scope,
                "occupancy-resource",
                Map.of("resource", resourceId, "from", period.from(), "to", period.to()),
                ResourceOccupancy.class,
                () -> readModel.resourceOccupancy(scope, resourceId, period));
    }

    @Override
    public Funnel funnel(ReportScope scope, DayRange days) {
        return cache.get(scope, "funnel", days(days), Funnel.class, () -> readModel.funnel(scope, days));
    }

    private static Map<String, @Nullable Object> days(DayRange days) {
        return Map.of("from", days.from(), "to", days.to());
    }
}
