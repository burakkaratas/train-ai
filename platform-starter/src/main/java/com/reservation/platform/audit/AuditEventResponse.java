package com.reservation.platform.audit;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Denetim kaydının bir satırı (ADR-0088). */
record AuditEventResponse(
        long id,
        Instant occurredAt,

        @Schema(description = "İşlemi yapan kullanıcı (token'ın sub'ı)")
        UUID actorId,

        String actorName,
        @Schema(description = "O anki rolleri") List<String> actorRoles,
        @Schema(example = "event.publish") String action,
        @Schema(example = "event") String targetType,

        @Schema(description = "Oluşturma reddedildiyse yok") @Nullable
        String targetId,

        @Schema(allowableValues = {"success", "failure"}) String outcome,

        @Schema(description = "Reddin hata kodu; yalnızca failure'da", example = "PLT-BUS-0003") @Nullable
        String errorCode,

        @Schema(type = "object", description = "Önceki durum, use case'in seçtiği alanlar") @Nullable
        JsonNode before,

        @Schema(type = "object", description = "Sonraki durum") @Nullable
        JsonNode after,

        @Schema(description = "İsteğin izi (trace)") @Nullable
        String traceId) {

    static AuditEventResponse from(AuditEvents.AuditEvent event, JsonMapper json) {
        return new AuditEventResponse(
                event.id(),
                event.occurredAt(),
                event.actorId(),
                event.actorName(),
                event.actorRoles(),
                event.action(),
                event.targetType(),
                event.targetId(),
                event.outcome(),
                event.errorCode(),
                event.before() == null ? null : json.readTree(event.before()),
                event.after() == null ? null : json.readTree(event.after()),
                event.traceId());
    }
}
