package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ResourceOccupancy} portunun PostgreSQL gerçekleştirimi (ADR-0036): {@code resource_occupancy} tablosu, düz SQL
 * ile. JPA entity'si yok: {@code tstzrange} sütununu Hibernate'e eşlemek bir tip kütüphanesi ister; burada üç sorgu
 * var. {@link JdbcClient} JPA işlemine katılır (aynı bağlantı): etkinliğin durumu ile doluluk birlikte yazılır.
 *
 * <p>Aralıklar {@code [)}: başlangıç dahil, bitiş hariç. 10:00-12:00 ile 12:00-14:00 kesişmez.
 */
@Repository
class JdbcResourceOccupancy implements ResourceOccupancy {

    private final JdbcClient jdbc;

    JdbcResourceOccupancy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * {@code ON CONFLICT DO NOTHING}: kısıt ihlali hata değil, "0 satır" olur. Hata olsaydı PostgreSQL işlemi bozardı
     * ({@code current transaction is aborted}); burada işlem sağlam kalır, karar use case'te verilir.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean occupy(ResourceId resource, EventId event, TimeRange range) {
        int written = jdbc.sql("""
                        insert into resource_occupancy (event_id, resource_id, period)
                        values (:event, :resource, tstzrange(:start, :end, '[)'))
                        on conflict do nothing""")
                .param("event", event.value())
                .param("resource", resource.value())
                .param("start", utc(range.start()))
                .param("end", utc(range.end()))
                .update();
        return written == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(EventId event) {
        jdbc.sql("delete from resource_occupancy where event_id = :event")
                .param("event", event.value())
                .update();
    }

    /** {@code &&} (kesişir) ve {@code resource_id =}: ikisini de dışlama kısıtının GiST indeksi karşılar. */
    @Override
    @Transactional(readOnly = true)
    public List<Occupation> within(ResourceId resource, TimeRange window) {
        return jdbc.sql("""
                        select o.event_id, e.name, e.starts_at, e.ends_at,
                               lower(o.period) as occupied_from, upper(o.period) as occupied_until
                        from resource_occupancy o
                        join event e on e.id = o.event_id
                        where o.resource_id = :resource
                          and o.period && tstzrange(:from, :until, '[)')
                        order by lower(o.period)""")
                .param("resource", resource.value())
                .param("from", utc(window.start()))
                .param("until", utc(window.end()))
                .query(JdbcResourceOccupancy::row)
                .list();
    }

    private static Occupation row(ResultSet rs, int rowNum) throws SQLException {
        return new Occupation(
                new EventId(Objects.requireNonNull(rs.getObject("event_id", UUID.class))),
                Objects.requireNonNull(rs.getString("name")),
                new TimeRange(instant(rs, "starts_at"), instant(rs, "ends_at")),
                new TimeRange(instant(rs, "occupied_from"), instant(rs, "occupied_until")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class))
                .toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
