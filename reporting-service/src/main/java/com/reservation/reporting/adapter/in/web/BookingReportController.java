package com.reservation.reporting.adapter.in.web;

import com.reservation.platform.security.AuthenticatedUser;
import com.reservation.reporting.application.port.in.BookingReports;
import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingQuery;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rapor API'si, sürüm 1 (ADR-0081). Sağlayıcı yalnızca kendi satırlarını görür; yönetici hepsini ya da seçtiği
 * sağlayıcınınkini. Müşteri 403 (rol hiyerarşisi: {@code hasRole('PROVIDER')} yöneticiyi de kapsar, müşteriyi değil).
 */
@Tag(name = "reports", description = "Raporlar: okuma modelinden, salt okur; veri asOf anına kadar (ADR-0078)")
@RestController
@RequestMapping("/api/v{version}/reports")
class BookingReportController {

    private final BookingReports reports;

    BookingReportController(BookingReports reports) {
        this.reports = reports;
    }

    @GetMapping(path = "/bookings", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "reportBookings",
            summary = "Kapsamdaki rezervasyonları açılış sırasıyla sayfa sayfa listeler",
            description =
                    "Açılış anı [from, to) aralığında (en çok 366 gün), durum verildiyse o durumdaki rezervasyonlar,"
                            + " eskiden yeniye. Sonraki sayfa için yanıttaki next değeri cursor olarak gönderilir. Veri okuma"
                            + " modelinden: son birkaç saniyenin değişikliği henüz yansımamış olabilir, yanıtın asOf'u verinin"
                            + " hangi ana kadar olduğunu söyler.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa rezervasyon")
    @ApiResponse(
            responseCode = "400",
            description = "size 1 ile 500 arasında değil (`PLT-VAL-0001`); from ya da to yok, tarih, durum ya da"
                    + " sağlayıcı okunamadı (`PLT-VAL-0002`); from to'dan önce değil (`RPT-VAL-0001`); aralık 366 günden"
                    + " uzun (`RPT-VAL-0002`); cursor okunamadı (`RPT-VAL-0003`)")
    @ApiResponse(
            responseCode = "403",
            description = "Müşteri: rol yetmiyor (`PLT-SEC-0002`); sağlayıcı başka bir sağlayıcının raporunu istedi"
                    + " (`RPT-BUS-0001`)")
    BookingReportResponse bookings(
            @Parameter(description = "Açılış anının alt sınırı, dahil (ISO 8601, ör. 2026-12-01T00:00:00Z)")
                    @RequestParam
                    Instant from,
            @Parameter(description = "Açılış anının üst sınırı, hariç") @RequestParam Instant to,
            @Parameter(description = "Son durum; yoksa hepsi") @RequestParam(required = false) @Nullable
                    BookingStatus status,
            @Parameter(
                            description =
                                    "Yönetici için sağlayıcı seçimi; yoksa hepsi. Sağlayıcı yalnızca kendi kimliğini"
                                            + " verebilir")
                    @RequestParam(required = false)
                    @Nullable
                    UUID providerId,
            @Parameter(description = "Önceki yanıtın next değeri; ilk sayfada yok")
                    @RequestParam(required = false)
                    @Nullable
                    String cursor,
            @Parameter(description = "Sayfadaki en çok satır")
                    @RequestParam(defaultValue = "100")
                    @Min(1)
                    @Max(BookingReports.MAX_SIZE)
                    int size,
            AuthenticatedUser user) {
        ReportScope scope = ReportScope.of(user.id(), user.isAdmin(), providerId);
        BookingQuery query = new BookingQuery(new ReportPeriod(from, to), status);
        BookingCursor after = cursor == null ? null : BookingCursor.decode(cursor);
        return BookingReportResponse.from(reports.bookings(scope, query, after, size));
    }
}
