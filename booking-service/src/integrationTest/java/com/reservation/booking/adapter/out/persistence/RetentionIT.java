package com.reservation.booking.adapter.out.persistence;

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
    void onlySettledBookingsPastTheirPeriodAreDeletedWithTheirHold() {
        insert("2015 bitti", "EXPIRED", "2015-12-01");
        insert("2016 değişti", "EXPIRED", "2016-02-01");
        insert("2015 açık", "PENDING_PAYMENT", "2015-12-01");

        purge();

        assertThat(names("select section from booking where created_at < '2016-01-01'"))
                .containsExactlyInAnyOrder("2016 değişti", "2015 açık");
        assertThat(names("select count(*)::text from booking_hold"
                        + " where booking_id < uuidv7('2016-01-01'::timestamptz - now())"))
                .as("silinen rezervasyonun koruma satırı da gitti")
                .containsExactly("2");
        execute("""
                with old as (delete from booking where created_at < '2016-01-01' returning hold_id)
                delete from booking_hold where hold_id in (select hold_id from old)""");
    }

    private void insert(String name, String status, String updatedAt) {
        jdbc.sql("""
                        with b as (insert into booking (id, customer_id, provider_id, kind, hold_id, event_id, section,
                                                        price_amount, price_currency, status, expires_at, created_at,
                                                        updated_at)
                                   values (uuidv7('2015-06-01'::timestamptz - now()), gen_random_uuid(), gen_random_uuid(), 'QUANTITY',
                                           gen_random_uuid(), gen_random_uuid(), :name, 10, 'TRY', :status,
                                           '2015-06-01', '2015-06-01', cast(:updated as timestamptz))
                                   returning id, hold_id)
                        insert into booking_hold (hold_id, booking_id) select hold_id, id from b""")
                .param("name", name)
                .param("status", status)
                .param("updated", updatedAt)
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
