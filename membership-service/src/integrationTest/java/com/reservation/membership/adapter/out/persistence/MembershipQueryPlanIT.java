package com.reservation.membership.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.QueryPlan;
import com.reservation.platform.test.ReservationPostgres;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;

/**
 * Üyelik sorgularının planı (ADR-0025): müşterinin üyelikleri {@code (customer_id, id)} indeksinden, planın
 * üyeleri {@code (plan_id, id)} indeksinden sırayla, vakti gelenler
 * {@code due_at}'ın kısmi indeksinden. Üyelikler testten sonra silinir; planı kalır (sürüm silinemez).
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MembershipQueryPlanIT {

    private static final int MEMBERSHIPS = 20_000;

    private static final int PLANS = 100;

    @Autowired
    JdbcTemplate jdbc;

    @Value("${reservation.persistence.schema}")
    String schema;

    private final UUID provider = UUID.randomUUID();

    /**
     * 2.000 müşteri, 10'ar üyelik; yüzde birinin vakti var, yıllar sonra (zamanlanmış iş dokunmasın).
     * Üyeler 100 plana dağılır: hepsi tek planda olsaydı birincil anahtarı geriye taramak da aynı sayfayı bulurdu.
     */
    @BeforeAll
    void fillTheTable() {
        jdbc.update("""
                insert into plan (id, provider_id, name, created_at)
                select gen_random_uuid(), ?, 'Plan ' || g, now() from generate_series(1, ?) g""", provider, PLANS);
        jdbc.update("""
                insert into plan_version (plan_id, number, price_amount, price_currency, period_months, discount_percent,
                                          early_access_hours, published_at)
                select id, 1, 100, 'TRY', 1, 0, 0, now() from plan where provider_id = ?""", provider);
        jdbc.update("""
                insert into membership (id, customer_id, provider_id, plan_id, plan_version, status, period, payment_attempt,
                                        payment_method, pay_by, started_at, valid_until, due_at, created_at, updated_at,
                                        revision)
                with plans as (select id, row_number() over (order by id) as n from plan where provider_id = ?)
                select uuidv7(), ('00000000-0000-4000-8000-' || lpad((g % 2000)::text, 12, '0'))::uuid, gen_random_uuid(),
                       plans.id, 1, 'EXPIRED', 1, 1, 'card', now(), now(), now(),
                       case when g % 100 = 0 then now() + make_interval(years => 10, mins => g) end, now(), now(), 0
                  from generate_series(1, ?) g join plans on plans.n = g % ? + 1""", provider, MEMBERSHIPS, PLANS);
        ReservationPostgres.analyze(schema, "membership");
        ReservationPostgres.analyze(schema, "plan_version");
    }

    @AfterAll
    void removeTheMemberships() {
        jdbc.update("delete from membership where plan_id in (select id from plan where provider_id = ?)", provider);
    }

    @Test
    void theCustomersMembershipsAreReadFromTheIndexInOrder() {
        assertThat(generic(JdbcMembershipRepository.OF_CUSTOMER_FIRST))
                .contains("membership_customer_id_idx", "Index Cond: (customer_id = $1)")
                .doesNotContain("Sort", "Seq Scan on membership");
        assertThat(generic(JdbcMembershipRepository.OF_CUSTOMER_BEFORE))
                .contains("membership_customer_id_idx", "Index Cond: ((customer_id = $1) AND (id < $2))")
                .doesNotContain("Sort", "Seq Scan on membership");
    }

    /** Bir planın üyeleri (step-15.7): kısmi indeksten sırayla, plan ne kadar büyük olursa olsun bir sayfa okunur. */
    @Test
    void theMembersOfAPlanAreReadFromThePartialIndexInOrder() {
        assertThat(generic(JdbcMembershipRepository.OF_PLAN_FIRST))
                .contains("membership_members_idx", "Index Cond: (plan_id = $1)")
                .doesNotContain("Sort", "Seq Scan on membership");
        assertThat(generic(JdbcMembershipRepository.OF_PLAN_BEFORE))
                .contains("membership_members_idx", "Index Cond: ((plan_id = $1) AND (id < $2))")
                .doesNotContain("Sort", "Seq Scan on membership");
    }

    @Test
    void theDueMembershipsAreReadFromThePartialIndex() {
        assertThat(generic(JdbcMembershipRepository.DUE))
                .contains("membership_due_idx", "Index Cond: (due_at <= $1)")
                .doesNotContain("Sort", "Seq Scan");
    }

    private String generic(String namedSql) {
        return QueryPlan.generic(schema, NamedParameterUtils.parseSqlStatementIntoString(namedSql))
                .text();
    }
}
