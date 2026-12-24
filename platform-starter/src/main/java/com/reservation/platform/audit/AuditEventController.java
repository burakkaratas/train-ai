package com.reservation.platform.audit;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Denetim kaydının okunması, yalnızca ADMIN (ADR-0089): backoffice'in zaman çizelgesi. Veritabanı olan her serviste aynı
 * adreste, hata mesajı API'si gibi (ADR-0026); her servis kendi şemasındaki kaydı gösterir. Gateway'den
 * {@code /api/v1/admin/<servis>/...} ile gelir.
 *
 * <p>Okumanın kendisi denetlenmez: değiştirmez, kaydı kimin okuduğu erişim logunda (ADR-0060).
 */
@Tag(name = "audit-events", description = "Denetim kaydı (yalnızca ADMIN)")
@RestController
@RequestMapping("/api/v1/admin/audit-events")
class AuditEventController {

    private final AuditEvents events;
    private final JsonMapper json;

    AuditEventController(AuditEvents events, JsonMapper json) {
        this.events = events;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            operationId = "listAuditEvents",
            summary = "Bir hedefin denetim kaydı, en yeniden eskiye",
            description = "Başarılı ve kuralın reddettiği değiştirici işlemler (ADR-0088); en çok "
                    + AuditEvents.LIMIT
                    + " satır.")
    @ApiResponse(responseCode = "200", description = "Satırlar; hedefin kaydı yoksa boş liste")
    @ApiResponse(responseCode = "400", description = "targetType ya da targetId yok veya çok uzun (`PLT-VAL-0002`)")
    @ApiResponse(responseCode = "403", description = "Yönetici değil (`PLT-SEC-0002`)")
    List<AuditEventResponse> list(
            @Parameter(description = "Hedefin türü (ör. event)") @RequestParam @NotBlank @Size(max = 100)
                    String targetType,
            @Parameter(description = "Hedefin kimliği") @RequestParam @NotBlank @Size(max = 255) String targetId) {
        return events.forTarget(targetType, targetId).stream()
                .map(event -> AuditEventResponse.from(event, json))
                .toList();
    }
}
