package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.platform.clickhouse.ClickHouseReads;
import com.reservation.reporting.application.port.out.AnalyticsReadModel;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.EventOccupancy;
import com.reservation.reporting.domain.Funnel;
import com.reservation.reporting.domain.ReportPeriod;
import com.reservation.reporting.domain.ReportScope;
import com.reservation.reporting.domain.ResourceOccupancy;
import com.reservation.reporting.domain.RevenueReport;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Analitik raporlar (ADR-0083). Gelir ve etkinlik doluluğu refreshable MV hedeflerinden ({@code revenue_daily},
 * {@code occupancy_event}), huni artımlı MV'nin durumlarından ({@code funnel_daily}), kaynak doluluğu ham
 * {@code fact_sale}'den okunur. Günler UTC; aralık {@code [from, to)}.
 */
@Repository
class ClickHouseAnalyticsReadModel implements AnalyticsReadModel {

    private final JdbcClient jdbc;
    private final ClickHouseReads reads;

    ClickHouseAnalyticsReadModel(JdbcClient jdbc, ClickHouseReads reads) {
        this.jdbc = jdbc;
        this.reads = reads;
    }

    /**
     * Gün ve para birimi başına toplanır: yönetici bütün sağlayıcıları görürse satırlar sağlayıcıdan bağımsız birleşir.
     * {@code as_of} hedefin bütün satırlarında aynı (yenileme hedefi atomik değiştirir); rapor boşsa da hedefin
     * kendisinden okunur, aralıktan bağımsız.
     */
    @Override
    public RevenueReport revenue(ReportScope scope, DayRange days) {
        return reads.read(() -> revenueQuery(scope, days));
    }

    private RevenueReport revenueQuery(ReportScope scope, DayRange days) {
        StringBuilder sql = new StringBuilder("""
                SELECT toString(day) AS day_text, currency, sum(net) AS net_total, sum(captured) AS captured_total,
                       sum(refunded) AS refunded_total
                FROM revenue_daily
                WHERE day >= toDate(:from) AND day < toDate(:to)
                """);
        Map<String, Object> parameters = days(days);
        ScopeFilter.where(scope, sql, parameters);
        sql.append("GROUP BY day, currency\nORDER BY day, currency").append(ScopeFilter.SETTINGS);
        List<RevenueReport.Day> rows = jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, _) -> new RevenueReport.Day(
                        LocalDate.parse(rs.getString("day_text")),
                        rs.getString("currency"),
                        rs.getBigDecimal("net_total"),
                        rs.getLong("captured_total"),
                        rs.getLong("refunded_total")))
                .list();
        return new RevenueReport(rows, revenueRefreshedAt(scope));
    }

    @Override
    public Optional<EventOccupancy> eventOccupancy(ReportScope scope, UUID eventId) {
        return reads.read(() -> eventOccupancyQuery(scope, eventId));
    }

    private Optional<EventOccupancy> eventOccupancyQuery(ReportScope scope, UUID eventId) {
        StringBuilder sql = new StringBuilder("""
                SELECT toString(resource_id) AS resource, toUnixTimestamp64Milli(starts_at) AS starts_ms, section,
                       numbered, capacity, sold, toUnixTimestamp64Milli(as_of) AS as_of_ms
                FROM occupancy_event
                WHERE event_id = toUUID(:event)
                """);
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("event", eventId.toString());
        ScopeFilter.where(scope, sql, parameters);
        sql.append("ORDER BY section").append(ScopeFilter.SETTINGS);
        List<OccupancyRow> rows = jdbc.sql(sql.toString())
                .params(parameters)
                .query(ClickHouseAnalyticsReadModel::occupancy)
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        OccupancyRow first = rows.getFirst();
        return Optional.of(new EventOccupancy(
                eventId,
                first.resourceId(),
                first.startsAt(),
                rows.stream().map(OccupancyRow::section).toList(),
                first.asOf()));
    }

    /**
     * Aralık satışlarının döneme düşen dakikaları: her satış dönemle kesiştirilir ({@code greatest}/{@code least}),
     * dönemin dışında kalan parçası sayılmaz. Payda dönemin bütün dakikaları; kaynağın açılış saatleri yok (ADR-0083).
     * Satır {@code FINAL} ile okunur: yeniden gelen satış iki kez sayılmaz.
     */
    @Override
    public ResourceOccupancy resourceOccupancy(ReportScope scope, UUID resourceId, ReportPeriod period) {
        return reads.read(() -> resourceOccupancyQuery(scope, resourceId, period));
    }

    private ResourceOccupancy resourceOccupancyQuery(ReportScope scope, UUID resourceId, ReportPeriod period) {
        StringBuilder sql = new StringBuilder("""
                SELECT sum(dateDiff('minute',
                               greatest(assumeNotNull(range_start), fromUnixTimestamp64Milli(:from, 'UTC')),
                               least(assumeNotNull(range_end), fromUnixTimestamp64Milli(:to, 'UTC')))) AS minutes
                FROM fact_sale FINAL
                WHERE allocation = 'RANGE'
                  AND resource_id = toUUID(:resource)
                  AND range_start < fromUnixTimestamp64Milli(:to, 'UTC')
                  AND range_end > fromUnixTimestamp64Milli(:from, 'UTC')
                """);
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("resource", resourceId.toString());
        parameters.put("from", period.from().toEpochMilli());
        parameters.put("to", period.to().toEpochMilli());
        ScopeFilter.where(scope, sql, parameters);
        sql.append(ScopeFilter.SETTINGS);
        long booked = jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, _) -> rs.getLong("minutes"))
                .single();
        long total = Duration.between(period.from(), period.to()).toMinutes();
        return new ResourceOccupancy(resourceId, period, booked, total, watermark(ChangeSource.SALE));
    }

    /**
     * Durum başına o duruma geçen ayrı rezervasyonlar. {@code uniqExactMerge} günleri ve sağlayıcıları birleştirir:
     * aralıkta iki gün aynı duruma geçen (yeniden gelen) rezervasyon bir sayılır.
     */
    @Override
    public Funnel funnel(ReportScope scope, DayRange days) {
        return reads.read(() -> funnelQuery(scope, days));
    }

    private Funnel funnelQuery(ReportScope scope, DayRange days) {
        StringBuilder sql = new StringBuilder("""
                SELECT status, uniqExactMerge(bookings) AS booking_count
                FROM funnel_daily
                WHERE day >= toDate(:from) AND day < toDate(:to)
                """);
        Map<String, Object> parameters = days(days);
        ScopeFilter.where(scope, sql, parameters);
        sql.append("GROUP BY status").append(ScopeFilter.SETTINGS);
        Map<BookingStatus, Long> counts = new EnumMap<>(BookingStatus.class);
        jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, _) -> Map.entry(BookingStatus.valueOf(rs.getString("status")), rs.getLong("booking_count")))
                .list()
                .forEach(entry -> counts.put(entry.getKey(), entry.getValue()));
        return new Funnel(counts, watermark(ChangeSource.BOOKING));
    }

    private record OccupancyRow(
            UUID resourceId,
            Instant startsAt,
            EventOccupancy.Section section,
            @Nullable Instant asOf) {}

    private static OccupancyRow occupancy(ResultSet rs, int rowNumber) throws SQLException {
        long asOf = rs.getLong("as_of_ms");
        Instant seen = rs.wasNull() ? null : Instant.ofEpochMilli(asOf);
        return new OccupancyRow(
                UUID.fromString(rs.getString("resource")),
                Instant.ofEpochMilli(rs.getLong("starts_ms")),
                new EventOccupancy.Section(
                        rs.getString("section"), rs.getBoolean("numbered"), rs.getLong("capacity"), rs.getLong("sold")),
                seen);
    }

    private static Map<String, Object> days(DayRange days) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("from", days.from().toString());
        parameters.put("to", days.to().toString());
        return parameters;
    }

    /** Gelir yenilemesinin gördüğü su seviyesi; hedef boşsa (henüz yenilenmediyse ya da olay yoksa) yok. */
    private @Nullable Instant revenueRefreshedAt(ReportScope scope) {
        return jdbc.sql("SELECT toUnixTimestamp64Milli(max(as_of)) AS latest FROM revenue_daily" + ScopeFilter.SETTINGS)
                .param("scope", ScopeFilter.value(scope))
                .query((rs, _) -> {
                    long latest = rs.getLong("latest");
                    return rs.wasNull() ? null : Instant.ofEpochMilli(latest);
                })
                .optional()
                .orElse(null);
    }

    /** Tüketicinin su seviyesi (ADR-0082): kaynağın okuma modeline yazılmış en yeni olayı. */
    private @Nullable Instant watermark(ChangeSource source) {
        return jdbc.sql("""
                        SELECT count() AS batches, toUnixTimestamp64Milli(max(occurred_at)) AS latest
                        FROM ingest_watermark WHERE source = :source""")
                .param("source", source.name())
                .query((rs, _) -> rs.getLong("batches") == 0 ? null : Instant.ofEpochMilli(rs.getLong("latest")))
                .optional()
                .orElse(null);
    }
}
