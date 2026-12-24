package com.reservation.backoffice.application;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Denetim kaydının bir satırı (ADR-0088); önce ve sonra JSON metni olarak. */
public record AuditEntry(
        Instant occurredAt,
        String actorName,
        String action,
        String outcome,
        @Nullable String errorCode,
        @Nullable String before,
        @Nullable String after) {}
