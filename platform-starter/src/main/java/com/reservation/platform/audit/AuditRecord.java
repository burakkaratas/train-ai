package com.reservation.platform.audit;

import com.reservation.platform.logging.EventOutcome;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir denetim satırı (ADR-0088). Sonuç, logdaki {@code event.outcome}'ın kelimesi (ADR-0060): {@code success} ya da
 * {@code failure}. {@code errorCode} yalnızca {@code failure}'da dolu; {@code before}/{@code after} JSON metni,
 * yalnızca {@code success}'te.
 */
record AuditRecord(
        UUID actorId,
        String actorName,
        Set<String> actorRoles,
        String action,
        String targetType,
        @Nullable String targetId,
        EventOutcome outcome,
        @Nullable String errorCode,
        @Nullable String before,
        @Nullable String after,
        @Nullable String traceId) {}
