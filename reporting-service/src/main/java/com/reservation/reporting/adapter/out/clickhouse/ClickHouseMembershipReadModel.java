package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.platform.clickhouse.ClickHouseReads;
import com.reservation.reporting.application.port.out.MembershipReadModel;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.MembershipReport;
import com.reservation.reporting.domain.MembershipReport.Members;
import com.reservation.reporting.domain.MembershipReport.PlanMembers;
import com.reservation.reporting.domain.MembershipRevenue;
import com.reservation.reporting.domain.ReportScope;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Üyelik raporları (ADR-0107), ham tablolardan: bir sağlayıcının üyeliği ve ücreti binlerle sayılır, anahtarın ilk sütunu
 * sağlayıcı; dakikada bir yenilenen görünüm (ADR-0083) burada yalnızca gecikme katardı. Satırlar {@code FINAL} ile okunur:
 * tekrar gelen olay iki kez sayılmaz. Günler UTC; aralık {@code [from, to)}.
 */
@Repository
class ClickHouseMembershipReadModel implements MembershipReadModel {

    private final JdbcClient jdbc;
    private final ClickHouseReads reads;

    ClickHouseMembershipReadModel(JdbcClient jdbc, ClickHouseReads reads) {
        this.jdbc = jdbc;
        this.reads = reads;
    }

    @Override
    public MembershipReport members(ReportScope scope, DayRange days) {
        return reads.read(() -> membersQuery(scope, days));
    }

    /** Bitmemiş üyeliğin {@code ended_at}'i {@code NULL}: karşılaştırması {@code NULL}, {@code countIf} onu saymaz. */
    private MembershipReport membersQuery(ReportScope scope, DayRange days) {
        StringBuilder sql = new StringBuilder("""
                WITH fromUnixTimestamp64Milli(:from, 'UTC') AS range_from,
                     fromUnixTimestamp64Milli(:to, 'UTC') AS range_to
                SELECT toString(plan_id) AS plan,
                       countIf(ended_at IS NULL) AS members,
                       countIf(status = 'PAST_DUE') AS past_due,
                       countIf(ended_at IS NULL AND cancel_requested) AS leaving,
                       countIf(started_at < range_from AND (ended_at IS NULL OR ended_at >= range_from)) AS at_start,
                       countIf(started_at >= range_from AND started_at < range_to) AS joined,
                       countIf(ended_at >= range_from AND ended_at < range_to) AS left_count,
                       countIf(started_at < range_from AND ended_at >= range_from AND ended_at < range_to) AS lost
                FROM membership_current FINAL
                WHERE 1 = 1
                """);
        Map<String, Object> parameters = days(days);
        ScopeFilter.where(scope, sql, parameters);
        sql.append("GROUP BY plan_id\nORDER BY members DESC, plan").append(ScopeFilter.SETTINGS);
        List<PlanMembers> plans = jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, _) -> new PlanMembers(
                        UUID.fromString(rs.getString("plan")),
                        new Members(
                                rs.getLong("members"),
                                rs.getLong("past_due"),
                                rs.getLong("leaving"),
                                rs.getLong("at_start"),
                                rs.getLong("joined"),
                                rs.getLong("left_count"),
                                rs.getLong("lost"))))
                .list();
        return new MembershipReport(
                plans, Watermark.of(jdbc, ChangeSource.MEMBERSHIP).orElse(null));
    }

    @Override
    public MembershipRevenue revenue(ReportScope scope, DayRange days) {
        return reads.read(() -> revenueQuery(scope, days));
    }

    private MembershipRevenue revenueQuery(ReportScope scope, DayRange days) {
        StringBuilder sql = new StringBuilder("""
                SELECT toString(toDate(occurred_at)) AS day_text, currency, sum(amount) AS amount_total,
                       count() AS payment_count
                FROM fact_membership_payment FINAL
                WHERE occurred_at >= fromUnixTimestamp64Milli(:from, 'UTC')
                  AND occurred_at < fromUnixTimestamp64Milli(:to, 'UTC')
                """);
        Map<String, Object> parameters = days(days);
        ScopeFilter.where(scope, sql, parameters);
        sql.append("GROUP BY day_text, currency\nORDER BY day_text, currency").append(ScopeFilter.SETTINGS);
        List<MembershipRevenue.Day> rows = jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, _) -> new MembershipRevenue.Day(
                        LocalDate.parse(rs.getString("day_text")),
                        rs.getString("currency"),
                        rs.getBigDecimal("amount_total"),
                        rs.getLong("payment_count")))
                .list();
        return new MembershipRevenue(
                rows, Watermark.of(jdbc, ChangeSource.MEMBERSHIP_PAYMENT).orElse(null));
    }

    private static Map<String, Object> days(DayRange days) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("from", millis(days.from()));
        parameters.put("to", millis(days.to()));
        return parameters;
    }

    private static long millis(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }
}
