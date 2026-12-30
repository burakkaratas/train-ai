package com.reservation.reporting.adapter.in.web;

import com.reservation.platform.security.AuthenticatedUser;
import com.reservation.reporting.application.port.in.MembershipReports;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.ReportScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Üyelik raporları, sürüm 1 (ADR-0107). Kapsam ve günler {@link AnalyticsReportController} gibi. */
@Tag(name = "reports", description = "Raporlar: okuma modelinden, salt okur; veri asOf anına kadar (ADR-0078)")
@RestController
@RequestMapping("/api/v{version}/reports")
class MembershipReportController {

    private final MembershipReports reports;

    MembershipReportController(MembershipReports reports) {
        this.reports = reports;
    }

    @GetMapping(path = "/memberships", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportMemberships",
            summary = "Üye sayıları ve ayrılma, toplam ve plan başına",
            description =
                    "Şimdiki üyeler; [from, to) aralığında katılan ve ayrılanlar (UTC günleri). Ayrılma oranı aralığın"
                            + " başındaki üyelere göre: aralıkta katılıp ayrılan oranda yok. Planın adı membership-service'te.")
    @ApiResponse(responseCode = "200", description = "Toplam ve planlar")
    @ApiResponse(responseCode = "400", description = AnalyticsReportController.DAYS_400)
    @ApiResponse(responseCode = "403", description = AnalyticsReportController.FORBIDDEN)
    MembershipReportResponse memberships(
            @Parameter(description = "İlk gün, dahil") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @Parameter(description = "Son gün, hariç") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @Parameter(description = "Yönetici için sağlayıcı seçimi; yoksa hepsi")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            AuthenticatedUser user) {
        return MembershipReportResponse.from(reports.members(scope(user, providerId), new DayRange(from, to)));
    }

    @GetMapping(path = "/membership-revenue", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportMembershipRevenue",
            summary = "Gün ve para birimi başına plan geliri",
            description =
                    "Alınan üyelik ücretleri, ücretin günü (UTC) [from, to) aralığında. Rezervasyon geliri değil: o"
                            + " `/revenue`'da, ikisi toplanmaz.")
    @ApiResponse(responseCode = "200", description = "Günler, eskiden yeniye")
    @ApiResponse(responseCode = "400", description = AnalyticsReportController.DAYS_400)
    @ApiResponse(responseCode = "403", description = AnalyticsReportController.FORBIDDEN)
    MembershipRevenueResponse revenue(
            @Parameter(description = "İlk gün, dahil") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @Parameter(description = "Son gün, hariç") @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @Parameter(description = "Yönetici için sağlayıcı seçimi; yoksa hepsi")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            AuthenticatedUser user) {
        return MembershipRevenueResponse.from(reports.revenue(scope(user, providerId), new DayRange(from, to)));
    }

    private static ReportScope scope(AuthenticatedUser user, @Nullable UUID providerId) {
        return ReportScope.of(user.id(), user.isAdmin(), providerId);
    }
}
