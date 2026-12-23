package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.EventOccupancy;
import com.reservation.reporting.domain.Funnel;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import com.reservation.reporting.domain.ResourceOccupancy;
import com.reservation.reporting.domain.RevenueReport;
import java.util.Optional;
import java.util.UUID;

/** Toplu raporların okuma modeli (ADR-0083); kapsam {@code provider_id} süzgecine çevrilir (ADR-0081). */
public interface AnalyticsReadModel {

    RevenueReport revenue(ReportScope scope, DayRange days);

    /** Kapsamda yayınlanmış etkinlik yoksa boş. */
    Optional<EventOccupancy> eventOccupancy(ReportScope scope, UUID eventId);

    ResourceOccupancy resourceOccupancy(ReportScope scope, UUID resourceId, ReportPeriod period);

    Funnel funnel(ReportScope scope, DayRange days);
}
