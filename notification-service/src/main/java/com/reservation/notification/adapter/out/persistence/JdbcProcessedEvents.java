package com.reservation.notification.adapter.out.persistence;

import com.reservation.notification.application.port.out.ProcessedEvents;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** İşlenmiş olaylar (ADR-0072): {@code processed_event}, olayın kimliği birincil anahtar. */
@Repository
class JdbcProcessedEvents implements ProcessedEvents {

    private final JdbcClient jdbc;

    JdbcProcessedEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean contains(UUID eventId) {
        return jdbc.sql("select exists (select 1 from processed_event where event_id = :id)")
                .param("id", eventId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public void add(UUID eventId, Instant at) {
        jdbc.sql("insert into processed_event (event_id, processed_at) values (:id, :at) on conflict do nothing")
                .param("id", eventId)
                .param("at", at.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    public int purgeBefore(Instant before) {
        return jdbc.sql("delete from processed_event where processed_at < :before")
                .param("before", before.atOffset(ZoneOffset.UTC))
                .update();
    }
}
