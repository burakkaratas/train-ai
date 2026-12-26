package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ResourceOccupancy} portunun PostgreSQL gerçekleştirimi (ADR-0036, ADR-0037): {@code resource_occupancy}
 * tablosu, düz SQL ile. JPA entity'si yok: {@code tstzrange} sütununu Hibernate'e eşlemek bir tip kütüphanesi ister.
 * {@link JdbcClient} JPA işlemine katılır (aynı bağlantı): etkinliğin durumu ile doluluk birlikte yazılır.
 *
 * <p>Aralıklar {@code [)}: başlangıç dahil, bitiş hariç. 10:00-12:00 ile 12:00-14:00 kesişmez.
 */
@Repository
class JdbcResourceOccupancy implements ResourceOccupancy {

    /**
     * Aynı kaynakta yeni aralıkla kesişen, süresi geçmiş tutmaları siler. Kısıt süresi geçen tutmayı bilmez; silinmezse
     * yeni aralığı engellerdi.
     *
     * <p>Satırlar kimlik sırasıyla kilitlenir ({@code order by id for update}), sonra silinir. Sırasız bir
     * {@code DELETE} iki işlemde aynı satırları farklı sırayla kilitleyebilir: biri A'yı tutup B'yi, öbürü B'yi tutup
     * A'yı bekler (kilitlenme, PostgreSQL birini {@code 40P01} ile düşürür). Aynı sıra bunu önler.
     */
    private static final String PURGE_OVERLAPPING = """
            delete from resource_occupancy
            where id in (select id from resource_occupancy
                         where resource_id = :resource
                           and expires_at <= :now
                           and period && tstzrange(:start, :end, '[)')
                         order by id
                         for update)""";

    private final JdbcClient jdbc;
    private final SaleRows sales;

    JdbcResourceOccupancy(JdbcClient jdbc, SaleRows sales) {
        this.jdbc = jdbc;
        this.sales = sales;
    }

    /**
     * {@code ON CONFLICT DO NOTHING}: kısıt ihlali hata değil, "0 satır" olur. Hata olsaydı PostgreSQL işlemi bozardı
     * ({@code current transaction is aborted}); burada işlem sağlam kalır, karar use case'te verilir.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean occupy(ResourceId resource, EventId event, TimeRange range, Instant now) {
        purgeOverlapping(resource, range, now);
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(RangeHold hold, TimeRange occupied, Instant now) {
        purgeOverlapping(hold.resourceId(), occupied, now);
        int written = jdbc.sql("""
                        insert into resource_occupancy
                            (hold_id, holder_id, resource_id, period, booked, price_amount, price_currency, expires_at)
                        values (:hold, :holder, :resource, tstzrange(:start, :end, '[)'),
                                tstzrange(:bookedStart, :bookedEnd, '[)'), :amount, :currency, :expires)
                        on conflict do nothing""")
                .param("hold", hold.id().value())
                .param("holder", hold.holderId())
                .param("resource", hold.resourceId().value())
                .param("start", utc(occupied.start()))
                .param("end", utc(occupied.end()))
                .param("bookedStart", utc(hold.range().start()))
                .param("bookedEnd", utc(hold.range().end()))
                .param("amount", hold.price().amount())
                .param("currency", hold.price().currency().getCurrencyCode())
                .param("expires", utc(hold.expiresAt()))
                .update();
        return written == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RangeHold> findHold(ResourceId resource, HoldId id, Instant now) {
        return jdbc.sql("""
                        select hold_id, resource_id, holder_id, lower(booked) as booked_from,
                               upper(booked) as booked_until, price_amount, price_currency, expires_at
                        from resource_occupancy
                        where hold_id = :hold and resource_id = :resource and expires_at > :now""")
                .param("hold", id.value())
                .param("resource", resource.value())
                .param("now", utc(now))
                .query(JdbcResourceOccupancy::hold)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseHold(HoldId id) {
        jdbc.sql("delete from resource_occupancy where hold_id = :hold")
                .param("hold", id.value())
                .update();
    }

    /** Kaynağın süresi olan satırları: tutmalar. Satılmış aralığın süresi yok, etkinliğin de. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int releaseHoldsOf(ResourceId resource) {
        return jdbc.sql("delete from resource_occupancy where resource_id = :resource and expires_at is not null")
                .param("resource", resource.value())
                .update();
    }

    /** Satış satırı önce (aynı satışın iki geri alması sıraya girer), sonra doluluk satırı silinir. */
    @Override
    @Transactional
    public boolean releaseSale(RangeSale sale, Instant now) {
        if (!sales.release(sale.holdId(), now)) {
            return false;
        }
        jdbc.sql("delete from resource_occupancy where hold_id = :hold and resource_id = :resource")
                .param("hold", sale.holdId().value())
                .param("resource", sale.resourceId().value())
                .update();
        return true;
    }

    /** Kısmi indeks ({@code expires_at is not null}) yalnızca tutmalara bakar. */
    @Override
    @Transactional
    public int purgeExpiredHolds(Instant now) {
        return jdbc.sql("delete from resource_occupancy where expires_at <= :now")
                .param("now", utc(now))
                .update();
    }

    /**
     * {@code &&} (kesişir) ve {@code resource_id =}: ikisini de dışlama kısıtının GiST indeksi karşılar. Etkinliğin adı
     * ve aralığı {@code event} tablosundan; tutmanın kim olduğu yazılmaz.
     */
    @Override
    @Transactional(readOnly = true)
    public List<Occupation> within(ResourceId resource, TimeRange window, Instant now) {
        return jdbc.sql("""
                        select o.event_id, e.name, o.expires_at,
                               coalesce(e.starts_at, lower(o.booked)) as booked_from,
                               coalesce(e.ends_at, upper(o.booked)) as booked_until,
                               lower(o.period) as occupied_from, upper(o.period) as occupied_until
                        from resource_occupancy o
                        left join event e on e.id = o.event_id
                        where o.resource_id = :resource
                          and o.period && tstzrange(:from, :until, '[)')
                          and (o.expires_at is null or o.expires_at > :now)
                        order by lower(o.period)""")
                .param("resource", resource.value())
                .param("from", utc(window.start()))
                .param("until", utc(window.end()))
                .param("now", utc(now))
                .query(JdbcResourceOccupancy::occupation)
                .list();
    }

    /**
     * Çağıranın işleminde. Önce tutmanın satırı: süresi geçmemişse süresi kaldırılır. Aynı tutmanın iki onayı satır
     * kilidinde sıraya girer; ikincisi kilitten sonra satırın yeni hâline bakar, süre artık yok, satırı yazmaz. Satır
     * yazılmadıysa satış satırına bakılır: varsa {@code ALREADY_SOLD}, yoksa tutmanın süresi dolmuştur. Satış satırı
     * yalnızca satır yazıldıysa eklenir: geri alınacak bir şey yoktur.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SaleOutcome sell(RangeSale sale, Instant now) {
        int sold = jdbc.sql("""
                        update resource_occupancy set expires_at = null
                        where hold_id = :hold and resource_id = :resource and expires_at > :now""")
                .param("hold", sale.holdId().value())
                .param("resource", sale.resourceId().value())
                .param("now", utc(now))
                .update();
        if (sold == 0) {
            return sales.find(SaleRows.Kind.RANGE, sale.holdId()).isPresent()
                    ? SaleOutcome.ALREADY_SOLD
                    : SaleOutcome.LOST;
        }
        sales.insert(SaleRows.Kind.RANGE, sale, null, null, 1, sale.resourceId().value());
        return SaleOutcome.SOLD;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RangeSale> findSale(HoldId id) {
        return sales.find(SaleRows.Kind.RANGE, id)
                .map(row -> new RangeSale(
                        row.holdId(),
                        new ResourceId(Objects.requireNonNull(row.resourceId(), "resourceId")),
                        row.holderId(),
                        jdbc.sql("""
                                select lower(booked) as booked_from, upper(booked) as booked_until
                                from resource_occupancy where hold_id = :hold""")
                                .param("hold", id.value())
                                .query((rs, rowNum) ->
                                        new TimeRange(instant(rs, "booked_from"), instant(rs, "booked_until")))
                                .single(),
                        row.price(),
                        row.soldBy(),
                        row.soldAt()));
    }

    private void purgeOverlapping(ResourceId resource, TimeRange range, Instant now) {
        jdbc.sql(PURGE_OVERLAPPING)
                .param("resource", resource.value())
                .param("now", utc(now))
                .param("start", utc(range.start()))
                .param("end", utc(range.end()))
                .update();
    }

    private static Occupation occupation(ResultSet rs, int rowNum) throws SQLException {
        TimeRange booked = new TimeRange(instant(rs, "booked_from"), instant(rs, "booked_until"));
        TimeRange occupied = new TimeRange(instant(rs, "occupied_from"), instant(rs, "occupied_until"));
        @Nullable UUID event = rs.getObject("event_id", UUID.class);
        if (event == null) {
            // Süresi olmayan tutma satılmıştır (ADR-0042).
            return rs.getObject("expires_at", OffsetDateTime.class) == null
                    ? Occupation.sold(booked, occupied)
                    : Occupation.hold(booked, occupied);
        }
        return Occupation.event(new EventId(event), Objects.requireNonNull(rs.getString("name")), booked, occupied);
    }

    private static RangeHold hold(ResultSet rs, int rowNum) throws SQLException {
        return new RangeHold(
                new HoldId(Objects.requireNonNull(rs.getObject("hold_id", UUID.class))),
                new ResourceId(Objects.requireNonNull(rs.getObject("resource_id", UUID.class))),
                Objects.requireNonNull(rs.getObject("holder_id", UUID.class)),
                new TimeRange(instant(rs, "booked_from"), instant(rs, "booked_until")),
                Money.of(
                        Objects.requireNonNull(rs.getBigDecimal("price_amount")),
                        Objects.requireNonNull(rs.getString("price_currency"))),
                instant(rs, "expires_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class))
                .toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
