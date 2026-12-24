package com.reservation.reporting.adapter.in.web;

import com.reservation.platform.audit.NotAudited;
import com.reservation.reporting.application.port.in.Reconciliations;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Okuma modelinin mutabakatı, elle (ADR-0087): yönetici bir günü hemen karşılaştırır. Zamanlanmış tur her gece dünü
 * karşılaştırır; bu uç nokta kaçan bir günü ya da onarımdan sonrasını görmek için. Sonuç metriğe de yazılır. POST:
 * okuma değil, iş yapar (iki servise ve ClickHouse'a sorgu), önbelleğe girmez.
 */
@Tag(name = "reconciliation", description = "Okuma modelinin sahipleriyle mutabakatı (ADR-0087)")
@RestController
@RequestMapping("/api/v{version}/reports/reconciliations")
class ReconciliationController {

    private final Reconciliations reconciliations;

    ReconciliationController(Reconciliations reconciliations) {
        this.reconciliations = reconciliations;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('ADMIN')")
    @NotAudited("yalnızca okur ve karşılaştırır, hiçbir şey yazmaz; sonucu metrik ve log (ADR-0087)")
    @Operation(
            operationId = "reconcileDay",
            summary = "Bir günün okuma modelini sahipleriyle karşılaştırır (yönetici)",
            description = "booking: günün açılan rezervasyonları, son durum başına; payment: son değişikliği günde olan"
                    + " sonuçlanmış ödemeler. Gün UTC. Yeniden deneme yok: o an yolda olan olay geçici fark yapabilir.")
    @ApiResponse(responseCode = "200", description = "Kaynak başına sonuç")
    @ApiResponse(responseCode = "400", description = "day yok ya da okunamadı (`PLT-VAL-0002`)")
    @ApiResponse(responseCode = "403", description = "Yönetici değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "502",
            description = "Sahip servise ulaşılamadı (`PLT-API-0001`) ya da hata döndü (`PLT-API-0002`)")
    @ApiResponse(responseCode = "503", description = "Sahibin devresi açık (`PLT-API-0004`), Retry-After ile")
    ReconciliationResponse reconcile(
            @Parameter(description = "Gün, UTC (ör. 2026-12-23)") @RequestParam @DateTimeFormat(iso = ISO.DATE)
                    LocalDate day) {
        return ReconciliationResponse.from(day, reconciliations.reconcile(day));
    }
}
