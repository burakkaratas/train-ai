package com.reservation.platform.audit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Bir hedefin denetim satırlarını okur (ADR-0089), en yeniden eskiye. Yalnızca yöneticinin zaman çizelgesi için: satırı
 * yazan {@link AuditLog}, okuyan bu sınıf; ikisi de tabloyu yalnızca kendi işi kadar bilir.
 */
final class AuditEvents {

    /** Zaman çizelgesi en çok bu kadar satır gösterir; daha eskisi sayfalama gelince (bugün tek hedefin geçmişi kısa). */
    static final int LIMIT = 100;

    private final JdbcClient jdbc;

    AuditEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<AuditEvent> forTarget(String targetType, String targetId) {
        return jdbc.sql("""
                        select id, occurred_at, actor_id, actor_name, actor_roles, action, target_type, target_id,
                               outcome, error_code, before_state::text as before_state, after_state::text as after_state,
                               trace_id
                        from audit_event
                        where target_type = :targetType and target_id = :targetId
                        order by id desc
                        limit :limit""")
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("limit", LIMIT)
                .query((row, _) -> read(row))
                .list();
    }

    private static AuditEvent read(ResultSet row) throws SQLException {
        return new AuditEvent(
                row.getLong("id"),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                row.getObject("actor_id", UUID.class),
                row.getString("actor_name"),
                Arrays.asList(row.getString("actor_roles").split(",")),
                row.getString("action"),
                row.getString("target_type"),
                row.getString("target_id"),
                row.getString("outcome"),
                row.getString("error_code"),
                row.getString("before_state"),
                row.getString("after_state"),
                row.getString("trace_id"));
    }

    /** Tablonun bir satırı; önce ve sonra JSON metni olarak. */
    record AuditEvent(
            long id,
            Instant occurredAt,
            UUID actorId,
            String actorName,
            List<String> actorRoles,
            String action,
            String targetType,
            @Nullable String targetId,
            String outcome,
            @Nullable String errorCode,
            @Nullable String before,
            @Nullable String after,
            @Nullable String traceId) {}
}
