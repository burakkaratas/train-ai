package com.reservation.platform.audit;

import java.util.TreeSet;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Denetim satırını {@code audit_event} tablosuna ekler; çağıranın transaction'ında. Okumak ya da değiştirmek yok. */
final class AuditLog {

    private final JdbcClient jdbc;

    AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void add(AuditRecord entry) {
        jdbc.sql("""
                        insert into audit_event (actor_id, actor_name, actor_roles, action, target_type, target_id,
                                                 outcome, error_code, before_state, after_state, trace_id)
                        values (:actorId, :actorName, :actorRoles, :action, :targetType, :targetId,
                                :outcome, :errorCode, cast(:before as jsonb), cast(:after as jsonb), :traceId)""")
                .param("actorId", entry.actorId())
                .param("actorName", entry.actorName())
                // Sıralı: aynı roller her satırda aynı yazılır, sorguda karşılaştırılabilir.
                .param("actorRoles", String.join(",", new TreeSet<>(entry.actorRoles())))
                .param("action", entry.action())
                .param("targetType", entry.targetType())
                .param("targetId", entry.targetId())
                .param("outcome", entry.outcome().value())
                .param("errorCode", entry.errorCode())
                .param("before", entry.before())
                .param("after", entry.after())
                .param("traceId", entry.traceId())
                .update();
    }
}
