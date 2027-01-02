package com.reservation.inventory.adapter.out.persistence;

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

    private static final String RESOURCE = "00000000-0000-7000-8000-000000002015";

    /** Satılmış kiralama: satış satırı ve aralığı. Süre satıştan değil, geri alındıysa o andan; aralıkta dönemin sonundan. */
    @Test
    void salesAndRentedRangesPastTheirPeriodAreDeleted() {
        execute("insert into resource (id, owner_id, name) values ('" + RESOURCE + "', gen_random_uuid(), 'Saklama')");
        sale("2015 satıldı", "2015-06-01", null);
        sale("2016 geri alındı", "2015-06-01", "2016-02-01");
        rental("2015-07-01", "2015-07-02");
        rental("2016-07-01", "2016-07-02");

        purge();

        assertThat(names("select sold_by from sale where resource_id = '" + RESOURCE + "'"))
                .containsExactly("2016 geri alındı");
        assertThat(names("select extract(year from upper(booked))::text from resource_occupancy where resource_id = '"
                        + RESOURCE + "'"))
                .containsExactly("2016");
        execute("delete from sale where resource_id = '" + RESOURCE + "'");
        execute("delete from resource_occupancy where resource_id = '" + RESOURCE + "'");
        execute("delete from resource where id = '" + RESOURCE + "'");
    }

    /** Slotun satışı silinince bağı boşalır, slot satılmış kalır. */
    @Test
    void aSlotStaysSoldWhenItsSaleIsDeleted() {
        execute("insert into resource (id, owner_id, name) values ('" + RESOURCE + "', gen_random_uuid(), 'Saklama')");
        execute("""
                insert into event (id, provider_id, name, resource_id, starts_at, ends_at, status, version)
                values ('%1$s', gen_random_uuid(), 'Saklama', '%1$s', '2015-07-01', '2015-07-02', 'PUBLISHED', 0)""".formatted(RESOURCE));
        execute("""
                with s as (insert into sale (hold_id, kind, holder_id, event_id, quantity, price_amount, price_currency,
                                             sold_by, sold_at)
                           values (uuidv7('2015-06-01'::timestamptz - now()), 'SLOT', gen_random_uuid(), '%1$s', 1, 10, 'TRY', 'test',
                                   '2015-06-01') returning hold_id)
                insert into event_slot (event_id, section, row_position, row_label, number, status, sale_id)
                select '%1$s', 'A', 0, 'A', 1, 'SOLD', hold_id from s""".formatted(RESOURCE));

        purge();

        assertThat(names("select status || coalesce(sale_id::text, '') from event_slot where event_id = '" + RESOURCE
                        + "'"))
                .containsExactly("SOLD");
        assertThat(names("select sold_by from sale where event_id = '" + RESOURCE + "'"))
                .isEmpty();
        execute("delete from event_slot where event_id = '" + RESOURCE + "'");
        execute("delete from event where id = '" + RESOURCE + "'");
        execute("delete from resource where id = '" + RESOURCE + "'");
    }

    @Test
    void localCopiesPastTheirPeriodAreDeleted() {
        execute("""
                insert into membership (id, customer_id, provider_id, version, discount_percent, early_access_hours,
                                        valid_until)
                select uuidv7('2015-06-01'::timestamptz - now()), gen_random_uuid(), gen_random_uuid(), 1, 10, 0, until
                  from unnest(array['2015-12-01'::timestamptz, '2016-02-01']) until""");
        execute("""
                insert into booking_allocation (booking_id, kind, hold_id, holder_id, event_id, recorded_at)
                select uuidv7('2015-06-01'::timestamptz - now()), 'SLOT', gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), recorded
                  from unnest(array['2015-12-01'::timestamptz, '2016-02-01']) recorded""");

        purge();

        assertThat(names(
                        "select extract(year from valid_until)::text from membership where valid_until < '2017-01-01'"))
                .containsExactly("2016");
        assertThat(
                        names(
                                "select extract(year from recorded_at)::text from booking_allocation where recorded_at < '2017-01-01'"))
                .containsExactly("2016");
        execute("delete from membership where valid_until < '2017-01-01'");
        execute("delete from booking_allocation where recorded_at < '2017-01-01'");
    }

    private void sale(String name, String soldAt, @Nullable String releasedAt) {
        jdbc.sql("""
                        insert into sale (hold_id, kind, holder_id, resource_id, quantity, price_amount, price_currency,
                                          sold_by, sold_at, released_at)
                        values (uuidv7('2015-06-01'::timestamptz - now()), 'RANGE', gen_random_uuid(), cast(:resource as uuid), 1, 10, 'TRY', :name,
                                cast(:sold as timestamptz), cast(:released as timestamptz))""")
                .param("resource", RESOURCE)
                .param("name", name)
                .param("sold", soldAt)
                .param("released", releasedAt)
                .update();
    }

    private void rental(String from, String until) {
        jdbc.sql("""
                        insert into resource_occupancy (id, resource_id, period, hold_id, holder_id, booked, price_amount,
                                                        price_currency)
                        values (uuidv7('2015-06-01'::timestamptz - now()), cast(:resource as uuid),
                                tstzrange(cast(:from as timestamptz), cast(:until as timestamptz)), gen_random_uuid(),
                                gen_random_uuid(), tstzrange(cast(:from as timestamptz), cast(:until as timestamptz)), 10,
                                'TRY')""")
                .param("resource", RESOURCE)
                .param("from", from)
                .param("until", until)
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
