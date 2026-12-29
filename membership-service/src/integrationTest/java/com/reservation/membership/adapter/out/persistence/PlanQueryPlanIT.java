package com.reservation.membership.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.QueryPlan;
import com.reservation.platform.test.ReservationPostgres;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;

/**
 * Plan listelerinin sorgu planı (ADR-0025): sağlayıcının planları {@code (provider_id, id)} indeksinden sırayla, her
 * planın yürürlükteki sürümü {@code plan_version}'ın birincil anahtarının sonundan. Satırlar kalıcı: {@code
 * plan_version}'dan uygulama rolü silemez; başka testin sağlayıcısına ait değiller.
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlanQueryPlanIT {

    private static final int PLANS = 20_000;

    @Autowired
    JdbcTemplate jdbc;

    @Value("${reservation.persistence.schema}")
    String schema;

    /** 500 sağlayıcı, 40'ar plan, her planın üç sürümü. Kimlikler eski tarihli: öbür testlerin planları sonra gelir. */
    @BeforeAll
    void fillTheTables() {
        jdbc.update("""
                with opened as (
                    insert into plan (id, provider_id, name, created_at)
                    select uuidv7(interval '-1 year'),
                           ('00000000-0000-4000-8000-' || lpad((g % 500)::text, 12, '0'))::uuid, 'Plan', now()
                      from generate_series(1, ?) g
                    returning id)
                insert into plan_version (plan_id, number, price_amount, price_currency, period_months,
                                          discount_percent, early_access_hours, published_at)
                select id, number, 100, 'TRY', 1, 0, 0, now() from opened, generate_series(1, 3) number""", PLANS);
        ReservationPostgres.analyze(schema, "plan");
        ReservationPostgres.analyze(schema, "plan_version");
    }

    @Test
    void theProvidersPlansAreReadFromTheIndexInOrder() {
        assertReadsProviderIndex(JdbcPlanRepository.OPEN_OF_PROVIDER_FIRST, "(provider_id = $1)");
        assertReadsProviderIndex(JdbcPlanRepository.OPEN_OF_PROVIDER_AFTER, "((provider_id = $1) AND (id > $2))");
        assertReadsProviderIndex(JdbcPlanRepository.OWNED_FIRST, "(provider_id = $1)");
        assertReadsProviderIndex(JdbcPlanRepository.OWNED_BEFORE, "((provider_id = $1) AND (id < $2))");
    }

    @Test
    void theOpenPlansAreReadByTheirIdentity() {
        assertThat(generic(JdbcPlanRepository.OPEN_FIRST).text())
                .contains("plan_pkey", "plan_version_pkey")
                .doesNotContain("Seq Scan");
        assertThat(generic(JdbcPlanRepository.OPEN_AFTER).text())
                .contains("Index Cond: (id > $1)", "plan_version_pkey")
                .doesNotContain("Seq Scan");
    }

    private void assertReadsProviderIndex(String sql, String condition) {
        QueryPlan plan = generic(sql);
        assertThat(plan.text())
                .as("%s", plan)
                .contains("plan_provider_id_idx", "Index Cond: " + condition, "plan_version_pkey")
                .doesNotContain("Seq Scan", "Sort");
    }

    private QueryPlan generic(String namedSql) {
        return QueryPlan.generic(schema, NamedParameterUtils.parseSqlStatementIntoString(namedSql));
    }
}
