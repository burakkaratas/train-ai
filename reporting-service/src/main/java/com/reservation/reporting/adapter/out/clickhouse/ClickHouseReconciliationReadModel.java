package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.platform.clickhouse.ClickHouseReads;
import com.reservation.reporting.application.port.out.ReconciliationReadModel;
import com.reservation.reporting.domain.DailyTotal;
import com.reservation.reporting.domain.ReportScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Mutabakatın okuma modeli tarafı (ADR-0087), sahibin uç noktasıyla aynı tanım. Bütün sağlayıcılar: kapsam yöneticinin
 * ({@link ReportScope.Everyone}), satır politikasının ayarı {@code all}.
 *
 * <ul>
 *   <li><b>Rezervasyon:</b> {@code booking_current FINAL}, açılış anı ({@code created_at}, kimlikten) günde; booking da
 *       kimliğin zamanıyla sayar.
 *   <li><b>Ödeme:</b> {@code fact_payment}'ta ödemenin son sürümü ({@code argMax(..., version)}), son sürümün anı günde;
 *       payment da son değişikliğin anıyla ({@code updated_at}, olayın anı) sayar. Önce günde bir sürümü olan ödemeler
 *       seçilir (bölüm budaması), sonra onların bütün sürümleri: ertesi gün iade edilen ödemenin son sürümü o gün değil,
 *       sayılmaz (sahipte de son değişikliği ertesi gün).
 * </ul>
 */
@Repository
class ClickHouseReconciliationReadModel implements ReconciliationReadModel {

    static final String BOOKINGS = """
            SELECT status, currency, count() AS records, sum(amount) AS total
            FROM booking_current FINAL
            WHERE created_at >= fromUnixTimestamp64Milli(:from, 'UTC')
              AND created_at < fromUnixTimestamp64Milli(:to, 'UTC')
            GROUP BY status, currency
            ORDER BY status, currency""" + ScopeFilter.SETTINGS;

    static final String PAYMENTS = """
            SELECT status, currency, count() AS records, sum(amount) AS total
            FROM (
                SELECT payment_id,
                       argMax(outcome, version) AS status,
                       argMax(currency, version) AS currency,
                       argMax(amount, version) AS amount,
                       argMax(occurred_at, version) AS last_at
                FROM fact_payment
                WHERE payment_id IN (
                    SELECT payment_id FROM fact_payment
                    WHERE occurred_at >= fromUnixTimestamp64Milli(:from, 'UTC')
                      AND occurred_at < fromUnixTimestamp64Milli(:to, 'UTC'))
                GROUP BY payment_id)
            WHERE last_at >= fromUnixTimestamp64Milli(:from, 'UTC')
              AND last_at < fromUnixTimestamp64Milli(:to, 'UTC')
            GROUP BY status, currency
            ORDER BY status, currency""" + ScopeFilter.SETTINGS;

    private final JdbcClient jdbc;
    private final ClickHouseReads reads;

    ClickHouseReconciliationReadModel(JdbcClient jdbc, ClickHouseReads reads) {
        this.jdbc = jdbc;
        this.reads = reads;
    }

    @Override
    public List<DailyTotal> bookings(ReportScope scope, LocalDate day) {
        return reads.read(() -> totals(BOOKINGS, scope, day));
    }

    @Override
    public List<DailyTotal> payments(ReportScope scope, LocalDate day) {
        return reads.read(() -> totals(PAYMENTS, scope, day));
    }

    private List<DailyTotal> totals(String sql, ReportScope scope, LocalDate day) {
        return jdbc.sql(sql)
                .param("from", day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                .param(
                        "to",
                        day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                .param("scope", ScopeFilter.value(scope))
                .query(ClickHouseReconciliationReadModel::total)
                .list();
    }

    private static DailyTotal total(ResultSet rs, int row) throws SQLException {
        return new DailyTotal(
                rs.getString("status"), rs.getString("currency"), rs.getLong("records"), rs.getBigDecimal("total"));
    }
}
