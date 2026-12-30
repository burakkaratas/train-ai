package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.reporting.domain.ChangeSource;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Tüketicinin su seviyesi (ADR-0082): kaynağın okuma modeline yazılmış en yeni olayının anı, kapsamdan bağımsız.
 * {@code ingest_watermark} kaynak başına en yeniyi tutar; {@code max} birleşmeden önce de doğru, {@code FINAL} gerekmez.
 */
final class Watermark {

    private Watermark() {}

    /** Kaynaktan henüz olay yazılmadıysa yok. */
    static Optional<Instant> of(JdbcClient jdbc, ChangeSource source) {
        return jdbc.sql("""
                        SELECT count() AS batches, toUnixTimestamp64Milli(max(occurred_at)) AS latest
                        FROM ingest_watermark WHERE source = :source""")
                .param("source", source.name())
                .query((rs, _) -> rs.getLong("batches") == 0
                        ? Optional.<Instant>empty()
                        : Optional.of(Instant.ofEpochMilli(rs.getLong("latest"))))
                .single();
    }
}
