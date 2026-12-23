package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.platform.clickhouse.ClickHouseReads;
import com.reservation.reporting.application.port.out.BookingReadModel;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingCursor;
import com.reservation.reporting.domain.BookingQuery;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.ReportScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code booking_current} üstünde rezervasyon listesi. Okuma {@code FINAL} ile: birleştirilmemiş eski sürümler tek
 * satıra iner, süzgeç son sürüme uygulanır (Kendin dene 2). Zamanlar milisaniye olarak taşınır
 * ({@code fromUnixTimestamp64Milli}): sürücünün saat dilimi yorumuna kalmaz.
 */
@Repository
class ClickHouseBookingReadModel implements BookingReadModel {

    /**
     * Takma adlar sütun adlarından farklı: ClickHouse takma adı WHERE ve ORDER BY'da da kullanır, sütunu gölgeler
     * ({@code toString(provider_id) AS provider_id} olsaydı süzgeç metni UUID'le karşılaştırırdı, sıra da metnin
     * sırası olurdu; Kendin dene 3).
     */
    private static final String COLUMNS = """
            SELECT toString(booking_id) AS booking, toString(provider_id) AS provider, status, allocation,
                   toString(event_id) AS event, section, toString(resource_id) AS resource, amount, currency,
                   toUnixTimestamp64Milli(created_at) AS created_ms, toUnixTimestamp64Milli(expires_at) AS expires_ms,
                   toUnixTimestamp64Milli(updated_at) AS updated_ms
            FROM booking_current FINAL
            WHERE created_at >= fromUnixTimestamp64Milli(:from, 'UTC')
              AND created_at < fromUnixTimestamp64Milli(:to, 'UTC')
            """;

    private final JdbcClient jdbc;
    private final ClickHouseReads reads;

    ClickHouseBookingReadModel(JdbcClient jdbc, ClickHouseReads reads) {
        this.jdbc = jdbc;
        this.reads = reads;
    }

    @Override
    public Slice bookings(ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int limit) {
        return reads.read(() -> bookingsQuery(scope, query, after, limit));
    }

    private Slice bookingsQuery(ReportScope scope, BookingQuery query, @Nullable BookingCursor after, int limit) {
        StringBuilder sql = new StringBuilder(COLUMNS);
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("from", query.period().from().toEpochMilli());
        parameters.put("to", query.period().to().toEpochMilli());
        ScopeFilter.where(scope, sql, parameters);
        BookingStatus status = query.status();
        if (status != null) {
            sql.append("  AND status = :status\n");
            parameters.put("status", status.name());
        }
        if (after != null) {
            sql.append("  AND (created_at, booking_id) > (fromUnixTimestamp64Milli(:afterCreatedAt, 'UTC'),"
                    + " toUUID(:afterBookingId))\n");
            parameters.put("afterCreatedAt", after.createdAt().toEpochMilli());
            parameters.put("afterBookingId", after.bookingId().toString());
        }
        sql.append("ORDER BY created_at, booking_id\nLIMIT :limit").append(ScopeFilter.SETTINGS);
        parameters.put("limit", limit);
        List<BookingRow> rows = jdbc.sql(sql.toString())
                .params(parameters)
                .query(ClickHouseBookingReadModel::row)
                .list();
        return new Slice(rows, asOf().orElse(null));
    }

    /**
     * Tüketicinin su seviyesi (ADR-0082): booking olaylarının okuma modeline yazılmış en yenisi, kapsamdan bağımsız.
     * Henüz olay yazılmadıysa yok. {@code ingest_watermark} kaynak başına en yeniyi tutar; {@code max} birleşmeden önce de
     * doğru, {@code FINAL} gerekmez.
     */
    private Optional<Instant> asOf() {
        return jdbc.sql("""
                        SELECT count() AS batches, toUnixTimestamp64Milli(max(occurred_at)) AS latest
                        FROM ingest_watermark WHERE source = :source""")
                .param("source", ChangeSource.BOOKING.name())
                .query((rs, _) -> rs.getLong("batches") == 0
                        ? Optional.<Instant>empty()
                        : Optional.of(Instant.ofEpochMilli(rs.getLong("latest"))))
                .single();
    }

    private static BookingRow row(ResultSet rs, int rowNumber) throws SQLException {
        return new BookingRow(
                UUID.fromString(rs.getString("booking")),
                UUID.fromString(rs.getString("provider")),
                BookingStatus.valueOf(rs.getString("status")),
                AllocationKind.valueOf(rs.getString("allocation")),
                uuid(rs.getString("event")),
                rs.getString("section"),
                uuid(rs.getString("resource")),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                Instant.ofEpochMilli(rs.getLong("created_ms")),
                Instant.ofEpochMilli(rs.getLong("expires_ms")),
                Instant.ofEpochMilli(rs.getLong("updated_ms")));
    }

    private static @Nullable UUID uuid(@Nullable String value) {
        return value == null ? null : UUID.fromString(value);
    }
}
