package com.reservation.reporting.application.port.in;

import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.EventOccupancy;
import com.reservation.reporting.domain.Funnel;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import com.reservation.reporting.domain.ResourceOccupancy;
import com.reservation.reporting.domain.RevenueReport;
import java.util.UUID;

/**
 * Toplu raporlar (ADR-0083). Kimi materialized view'dan (gelir ve doluluk refreshable, huni artımlı), kimi ham tablodan
 * (kaynağın doluluğu). Her biri kapsamla başlar (ADR-0081).
 */
public interface AnalyticsReports {

    /** Günlük net gelir. */
    RevenueReport revenue(ReportScope scope, DayRange days);

    /**
     * Yayınlanmış etkinliğin bölüm başına doluluğu. Etkinlik kapsamda yoksa (yayınlanmamış, iptal edilmiş, başkasının)
     * {@code RPT-BUS-0002} (404): başkasının etkinliğinin varlığı söylenmez.
     */
    EventOccupancy eventOccupancy(ReportScope scope, UUID eventId);

    /** Kiralanan kaynağın dönemdeki doluluğu; satışı yoksa 0 dakika. */
    ResourceOccupancy resourceOccupancy(ReportScope scope, UUID resourceId, ReportPeriod period);

    /** Dönüşüm hunisi. */
    Funnel funnel(ReportScope scope, DayRange days);
}
