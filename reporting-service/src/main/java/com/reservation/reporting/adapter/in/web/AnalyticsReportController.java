package com.reservation.reporting.adapter.in.web;

import com.reservation.platform.security.AuthenticatedUser;
import com.reservation.reporting.application.port.in.AnalyticsReports;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Analitik raporlar, sürüm 1 (ADR-0083): gelir, doluluk, huni. Kapsam {@link BookingReportController} gibi; günler UTC,
 * aralık {@code [from, to)}. Gelir ve etkinlik doluluğu dakikada bir yenilenen görünümlerden: yanıtın {@code asOf}'u
 * yenilemenin gördüğü en yeni olay.
 *
 * <p>Günler {@code ISO.DATE} ile okunur: belirtilmezse Spring {@code LocalDate}'i sunucunun yereline göre çözer, Türkçe
 * yerelde {@code 24.12.2026} de kabul edilirdi; API'nin biçimi sunucunun diline bağlı olmamalı.
 */
@Tag(name = "reports", description = "Raporlar: okuma modelinden, salt okur; veri asOf anına kadar (ADR-0078)")
@RestController
@RequestMapping("/api/v{version}/reports")
class AnalyticsReportController {

    private static final String DAYS_400 = "from ya da to yok ya da okunamadı (`PLT-VAL-0002`); from to'dan önce değil"
            + " (`RPT-VAL-0001`); aralık 366 günden uzun (`RPT-VAL-0002`)";
    private static final String FORBIDDEN = "Müşteri: rol yetmiyor (`PLT-SEC-0002`); sağlayıcı başka bir sağlayıcının"
            + " raporunu istedi (`RPT-BUS-0001`)";

    private final AnalyticsReports reports;

    AnalyticsReportController(AnalyticsReports reports) {
        this.reports = reports;
    }

    @GetMapping(path = "/revenue", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportRevenue",
            summary = "Gün ve para birimi başına net gelir",
            description = "Alınan eksi iade edilen, ödemenin günü (UTC) [from, to) aralığında. Görünüm dakikada bir"
                    + " yenilenir: son ödemeler henüz yansımamış olabilir.")
    @ApiResponse(responseCode = "200", description = "Günler, eskiden yeniye")
    @ApiResponse(responseCode = "400", description = DAYS_400)
    @ApiResponse(responseCode = "403", description = FORBIDDEN)
    RevenueResponse revenue(
            @Parameter(description = "İlk gün, dahil (ör. 2026-12-01)") @RequestParam @DateTimeFormat(iso = ISO.DATE)
                    LocalDate from,
            @Parameter(description = "Son gün, hariç") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @Parameter(description = "Yönetici için sağlayıcı seçimi; yoksa hepsi")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            AuthenticatedUser user) {
        return RevenueResponse.from(reports.revenue(scope(user, providerId), new DayRange(from, to)));
    }

    @GetMapping(path = "/occupancy/events/{eventId}", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportEventOccupancy",
            summary = "Yayınlanmış bir etkinliğin bölüm başına doluluğu",
            description = "Satılan birim / bölümün kapasitesi. İptal edilen ve taslak etkinlik raporda yok. Görünüm"
                    + " dakikada bir yenilenir.")
    @ApiResponse(responseCode = "200", description = "Bölümler, adına göre")
    @ApiResponse(responseCode = "400", description = "Etkinlik ya da sağlayıcı okunamadı (`PLT-VAL-0002`)")
    @ApiResponse(responseCode = "403", description = FORBIDDEN)
    @ApiResponse(
            responseCode = "404",
            description =
                    "Kapsamda yayınlanmış böyle bir etkinlik yok ya da görünüm henüz yenilenmedi (`RPT-BUS-0002`)")
    EventOccupancyResponse eventOccupancy(
            @PathVariable UUID eventId,
            @Parameter(description = "Yönetici için sağlayıcı seçimi; yoksa hepsi")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            AuthenticatedUser user) {
        return EventOccupancyResponse.from(reports.eventOccupancy(scope(user, providerId), eventId));
    }

    @GetMapping(path = "/occupancy/resources/{resourceId}", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportResourceOccupancy",
            summary = "Kiralanan bir kaynağın dönemdeki doluluğu",
            description =
                    "Satılan aralıkların [from, to) dönemine düşen dakikaları / dönemin bütün dakikaları. Kaynağın"
                            + " açılış saatleri yok: payda gece dahil bütün dönem.")
    @ApiResponse(responseCode = "200", description = "Dakikalar ve oran")
    @ApiResponse(
            responseCode = "400",
            description = "from ya da to yok, tarih ya da kaynak okunamadı (`PLT-VAL-0002`); from to'dan önce değil"
                    + " (`RPT-VAL-0001`); aralık 366 günden uzun (`RPT-VAL-0002`)")
    @ApiResponse(responseCode = "403", description = FORBIDDEN)
    ResourceOccupancyResponse resourceOccupancy(
            @PathVariable UUID resourceId,
            @Parameter(description = "Dönemin başı, dahil (ISO 8601)") @RequestParam Instant from,
            @Parameter(description = "Dönemin sonu, hariç") @RequestParam Instant to,
            @Parameter(description = "Yönetici için sağlayıcı seçimi; yoksa hepsi")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            AuthenticatedUser user) {
        return ResourceOccupancyResponse.from(
                reports.resourceOccupancy(scope(user, providerId), resourceId, new ReportPeriod(from, to)));
    }

    @GetMapping(path = "/funnel", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportFunnel",
            summary = "Durum başına o duruma geçen rezervasyonlar",
            description = "Geçişin günü (UTC) [from, to) aralığında; bir rezervasyon her duruma bir kez sayılır. Açılan"
                    + " (PENDING_PAYMENT) ile onaylanan (CONFIRMED) arasındaki oran dönüşüm.")
    @ApiResponse(responseCode = "200", description = "Durumlar ve sayıları")
    @ApiResponse(responseCode = "400", description = DAYS_400)
    @ApiResponse(responseCode = "403", description = FORBIDDEN)
    FunnelResponse funnel(
            @Parameter(description = "İlk gün, dahil") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @Parameter(description = "Son gün, hariç") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @Parameter(description = "Yönetici için sağlayıcı seçimi; yoksa hepsi")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            AuthenticatedUser user) {
        return FunnelResponse.from(reports.funnel(scope(user, providerId), new DayRange(from, to)));
    }

    private static ReportScope scope(AuthenticatedUser user, @Nullable UUID providerId) {
        return ReportScope.of(user.id(), user.isAdmin(), providerId);
    }
}
