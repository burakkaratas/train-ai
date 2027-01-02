package com.reservation.saga.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.retention.RetentionProperties;
import com.reservation.platform.retention.RetentionPurge;
import com.reservation.platform.retention.RetentionRule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Servisin saklama kuralları (ADR-0109) gerçek şemada. Saat 2026'nın ortası, sınır 1 Ocak 2016: yalnızca testin eski
 * satırları silinir, öbür testlerinkine dokunulmaz.
 */
@SpringBootTest
class RetentionIT {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC);

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private List<RetentionRule> rules;

    @Test
    void onlyFinishedSagasPastTheirPeriodAreDeletedWithTheirSteps() {
        insert("2015 bitti", "PAYMENT_FAILED", "2015-12-01", null);
        insert("2016 değişti", "PAYMENT_FAILED", "2016-02-01", null);
        insert("2015 sürüyor", "CHARGING", "2015-12-01", "2015-12-02");

        purge();

        assertThat(
                        names(
                                "select s.method from saga s join saga_step p on p.saga_id = s.id where s.created_at < '2016-01-01'"))
                .containsExactlyInAnyOrder("2016 değişti", "2015 sürüyor");
        assertThat(names("select command from saga_step where at < '2016-01-01' order by command"))
                .hasSize(2);
        execute("delete from saga_step where at < '2016-01-01'");
        execute("delete from saga where created_at < '2016-01-01'");
    }

    private void insert(String name, String status, String updatedAt, @Nullable String deadline) {
        jdbc.sql("""
                        with s as (insert into saga (id, booking_id, request_key, status, customer_id, provider_id, amount,
                                                     currency, method, allocation_kind, target_id, hold_id, attempts,
                                                     deadline, version, created_at, updated_at)
                                   values (uuidv7('2015-06-01'::timestamptz - now()), gen_random_uuid(), :name, :status, gen_random_uuid(),
                                           gen_random_uuid(), 10, 'TRY', :name, 'SLOT', gen_random_uuid(),
                                           gen_random_uuid(), 0, cast(:deadline as timestamptz), 1, '2015-06-01',
                                           cast(:updated as timestamptz))
                                   returning id)
                        insert into saga_step (saga_id, to_status, command, attempts, at)
                        select id, :status, :name, 0, '2015-06-01' from s""")
                .param("name", name)
                .param("status", status)
                .param("updated", updatedAt)
                .param("deadline", deadline)
                .update();
    }

    private void purge() {
        new RetentionPurge(jdbc, new RetentionProperties(true, 10, 3, LocalTime.NOON), rules, CLOCK).purge();
    }

    private void execute(String sql) {
        jdbc.sql(sql).update();
    }

    private List<String> names(String sql) {
        return jdbc.sql(sql)
                .query((rs, _) -> Objects.requireNonNull(rs.getString(1)))
                .list();
    }
}
