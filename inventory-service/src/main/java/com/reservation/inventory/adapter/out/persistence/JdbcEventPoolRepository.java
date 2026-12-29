package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Pool;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.SectionCode;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * {@link EventPoolRepository} portunun PostgreSQL gerçekleştirimi (ADR-0040): {@code event_pool} ve {@code pool_hold},
 * düz SQL ile. Kural tek bir yerde: havuzun satırı kilitliyken boş yer sayılır.
 */
@Repository
class JdbcEventPoolRepository implements EventPoolRepository {

    /** Tablodaki süresi dolmamış tutmaların toplamı, havuz başına. */
    private static final String HELD = """
            coalesce((select sum(h.quantity) from pool_hold h
                      where h.event_id = p.event_id and h.section = p.section and h.held_until > :now), 0)""";

    private final JdbcClient jdbc;
    private final SaleRows sales;

    JdbcEventPoolRepository(JdbcClient jdbc, SaleRows sales) {
        this.jdbc = jdbc;
        this.sales = sales;
    }

    /** {@code MANDATORY}: havuzlar yayınlamayla aynı işlemde oluşur. Tek cümle, kaynağın ayakta satırlarından. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int createFor(Event event) {
        return jdbc.sql("""
                        insert into event_pool (event_id, section, capacity)
                        select :event, r.section, r.capacity
                        from resource_row r
                        where r.resource_id = :resource and r.capacity is not null""")
                .param("event", event.id().value())
                .param("resource", event.resourceId().value())
                .update();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Pool> find(EventId event, SectionCode section, Instant now) {
        return jdbc.sql("select p.section, p.capacity, p.sold, " + HELD + """
                         as held
                        from event_pool p
                        where p.event_id = :event and p.section = :section""")
                .param("event", event.value())
                .param("section", section.value())
                .param("now", utc(now))
                .query(JdbcEventPoolRepository::pool)
                .optional();
    }

    /**
     * Kendi işleminde (ADR-0033). Önce havuzun satırı {@code FOR UPDATE} ile kilitlenir, sonra tutulanlar <b>ayrı bir
     * cümleyle</b> sayılır. Aynı havuza aynı anda gelen ikinci yazma kilitte bekler, ilki bitince sayar; READ
     * COMMITTED'da her cümle kendi anlık görüntüsünü alır, ilkinin satırını görür. Kilit ve sayım tek cümlede olsaydı
     * alt sorgu cümlenin başındaki görüntüyle hesaplanırdı: PostgreSQL kilidi bekledikten sonra yalnızca kilitlenen
     * satırı yeniden okur, alt sorguyu değil. 20 yere 30 istekte 23 kazanan çıkmıştı (ADR-0040).
     */
    @Override
    @Transactional
    public int holdInDatabase(QuantityHold hold, Instant now) {
        int free = jdbc.sql("""
                        select capacity - sold from event_pool
                        where event_id = :event and section = :section
                        for update""")
                .param("event", hold.eventId().value())
                .param("section", hold.section().value())
                .query(Integer.class)
                .single();
        int held = jdbc.sql("""
                        select coalesce(sum(quantity), 0) from pool_hold
                        where event_id = :event and section = :section and held_until > :now""")
                .param("event", hold.eventId().value())
                .param("section", hold.section().value())
                .param("now", utc(now))
                .query(Integer.class)
                .single();
        int available = free - held;
        if (available >= hold.quantity()) {
            Money price = hold.price();
            jdbc.sql("""
                            insert into pool_hold (id, event_id, section, holder_id, quantity, held_until,
                                                   price_amount, price_currency)
                            values (:id, :event, :section, :holder, :quantity, :until, :amount, :currency)""")
                    .param("id", hold.id().value())
                    .param("event", hold.eventId().value())
                    .param("section", hold.section().value())
                    .param("holder", hold.holderId())
                    .param("quantity", hold.quantity())
                    .param("until", utc(hold.expiresAt()))
                    .param("amount", price == null ? null : price.amount())
                    .param("currency", price == null ? null : price.currency().getCurrencyCode())
                    .update();
        }
        return available;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<QuantityHold> findHeldInDatabase(EventId event, SectionCode section, HoldId id, Instant now) {
        return jdbc.sql("""
                        select id, event_id, section, holder_id, quantity, held_until, price_amount, price_currency
                        from pool_hold
                        where id = :id and event_id = :event and section = :section and held_until > :now""")
                .param("id", id.value())
                .param("event", event.value())
                .param("section", section.value())
                .param("now", utc(now))
                .query(JdbcEventPoolRepository::hold)
                .optional();
    }

    @Override
    @Transactional
    public void releaseInDatabase(HoldId id) {
        jdbc.sql("delete from pool_hold where id = :id").param("id", id.value()).update();
    }

    @Override
    @Transactional
    public int purgeExpiredHolds(Instant now) {
        return jdbc.sql("delete from pool_hold where held_until <= :now")
                .param("now", utc(now))
                .update();
    }

    /**
     * Önce satış satırı (aynı tutmanın iki onayı birincil anahtarda sıraya girer), sonra {@link #holdInDatabase}'deki
     * sıra: havuzun satırı kilitlenir, öbür tablo tutmaları ayrı bir cümleyle sayılır. Bu tutmanın kendi tablo satırı
     * (Redis kapalıyken yazıldıysa) sayıma girmez ve silinir. Yer yetmezse işlem geri alınır, satış satırı da gider.
     */
    @Override
    @Transactional
    public SaleOutcome sell(QuantitySale sale, Instant now) {
        if (!sales.insert(
                SaleRows.Kind.QUANTITY,
                sale,
                sale.eventId().value(),
                sale.section().value(),
                sale.quantity(),
                null)) {
            return SaleOutcome.ALREADY_SOLD;
        }
        int free = jdbc.sql("""
                        select capacity - sold from event_pool
                        where event_id = :event and section = :section
                        for update""")
                .param("event", sale.eventId().value())
                .param("section", sale.section().value())
                .query(Integer.class)
                .single();
        int heldByOthers = jdbc.sql("""
                        select coalesce(sum(quantity), 0) from pool_hold
                        where event_id = :event and section = :section and held_until > :now and id <> :hold""")
                .param("event", sale.eventId().value())
                .param("section", sale.section().value())
                .param("now", utc(now))
                .param("hold", sale.holdId().value())
                .query(Integer.class)
                .single();
        if (free - heldByOthers < sale.quantity()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return SaleOutcome.LOST;
        }
        jdbc.sql("update event_pool set sold = sold + :quantity where event_id = :event and section = :section")
                .param("quantity", sale.quantity())
                .param("event", sale.eventId().value())
                .param("section", sale.section().value())
                .update();
        jdbc.sql("delete from pool_hold where id = :hold")
                .param("hold", sale.holdId().value())
                .update();
        return SaleOutcome.SOLD;
    }

    /** Satış satırı önce (aynı satışın iki geri alması sıraya girer), sonra havuzun satılanı düşer. */
    @Override
    @Transactional
    public boolean releaseSale(QuantitySale sale, Instant now) {
        if (!sales.release(sale.holdId(), now)) {
            return false;
        }
        jdbc.sql("update event_pool set sold = sold - :quantity where event_id = :event and section = :section")
                .param("quantity", sale.quantity())
                .param("event", sale.eventId().value())
                .param("section", sale.section().value())
                .update();
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<QuantitySale> findSale(HoldId id) {
        return sales.find(SaleRows.Kind.QUANTITY, id)
                .map(row -> new QuantitySale(
                        row.holdId(),
                        new EventId(Objects.requireNonNull(row.eventId(), "eventId")),
                        new SectionCode(Objects.requireNonNull(row.section(), "section")),
                        row.holderId(),
                        row.quantity(),
                        row.price(),
                        row.soldBy(),
                        row.soldAt()));
    }

    private static Pool pool(ResultSet rs, int rowNum) throws SQLException {
        return new Pool(
                new SectionCode(Objects.requireNonNull(rs.getString("section"))),
                rs.getInt("capacity"),
                rs.getInt("sold"),
                rs.getInt("held"));
    }

    private static QuantityHold hold(ResultSet rs, int rowNum) throws SQLException {
        BigDecimal amount = rs.getBigDecimal("price_amount");
        String currency = rs.getString("price_currency");
        return new QuantityHold(
                new HoldId(Objects.requireNonNull(rs.getObject("id", UUID.class))),
                new EventId(Objects.requireNonNull(rs.getObject("event_id", UUID.class))),
                new SectionCode(Objects.requireNonNull(rs.getString("section"))),
                Objects.requireNonNull(rs.getObject("holder_id", UUID.class)),
                rs.getInt("quantity"),
                Objects.requireNonNull(rs.getObject("held_until", OffsetDateTime.class))
                        .toInstant(),
                amount == null || currency == null ? null : Money.of(amount, currency));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
