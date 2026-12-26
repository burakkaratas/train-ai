package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Sale;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code sale} tablosu (ADR-0042): üç türün satış satırı. Türün kendi izini (slotlar, havuz, aralık) türün deposu yazar;
 * bu sınıf yalnızca ortak satırı yazar ve okur. Depoların işleminde çalışır, kendi işlemi yok.
 */
@Component
class SaleRows {

    /** Tablodaki {@code kind}. */
    enum Kind {
        SLOT,
        QUANTITY,
        RANGE
    }

    /** Satış satırı; türe özgü alanlar (bölüm, adet, kaynak) türün deposunda yorumlanır. */
    record Row(
            HoldId holdId,
            UUID holderId,
            @Nullable UUID eventId,
            @Nullable String section,
            int quantity,
            @Nullable UUID resourceId,
            Money price,
            String soldBy,
            Instant soldAt) {}

    private final JdbcClient jdbc;

    SaleRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Satış satırını yazar. Bu tutmanın satırı zaten varsa yazmaz ve {@code false} döner: aynı tutmanın başka bir onayı
     * önce bitti. Aynı anda gelen iki onayda ikincisi birincil anahtarın kilidinde bekler; birinci onaylanırsa
     * {@code false}, geri alınırsa yazar.
     */
    boolean insert(
            Kind kind,
            Sale sale,
            @Nullable UUID eventId,
            @Nullable String section,
            int quantity,
            @Nullable UUID resourceId) {
        return jdbc.sql("""
                        insert into sale (hold_id, kind, holder_id, event_id, section, quantity, resource_id,
                                          price_amount, price_currency, sold_by, sold_at)
                        values (:hold, :kind, :holder, :event, :section, :quantity, :resource,
                                :amount, :currency, :soldBy, :soldAt)
                        on conflict (hold_id) do nothing""")
                        .param("hold", sale.holdId().value())
                        .param("kind", kind.name())
                        .param("holder", sale.holderId())
                        .param("event", eventId)
                        .param("section", section)
                        .param("quantity", quantity)
                        .param("resource", resourceId)
                        .param("amount", sale.price().amount())
                        .param("currency", sale.price().currency().getCurrencyCode())
                        .param("soldBy", sale.soldBy())
                        .param("soldAt", utc(sale.soldAt()))
                        .update()
                == 1;
    }

    /**
     * Satışı geri alındı diye işaretler (ADR-0094); satır kalır (tekrar gelen komut aynı sonucu bulur). Zaten geri
     * alınmışsa {@code false}.
     */
    boolean release(HoldId id, Instant now) {
        return jdbc.sql("update sale set released_at = :now where hold_id = :hold and released_at is null")
                        .param("now", utc(now))
                        .param("hold", id.value())
                        .update()
                == 1;
    }

    /** Satışın geri alındığı an; satış yoksa ya da geri alınmadıysa boş. */
    Optional<Instant> releasedAt(HoldId id) {
        return jdbc.sql("select released_at from sale where hold_id = :hold")
                .param("hold", id.value())
                .query((rs, _) -> Optional.ofNullable(rs.getObject("released_at", OffsetDateTime.class)))
                .optional()
                .flatMap(released -> released.map(OffsetDateTime::toInstant));
    }

    /** Bu tutmanın bu türdeki satış satırı. */
    Optional<Row> find(Kind kind, HoldId id) {
        return jdbc.sql("""
                        select hold_id, holder_id, event_id, section, quantity, resource_id,
                               price_amount, price_currency, sold_by, sold_at
                        from sale
                        where hold_id = :hold and kind = :kind""")
                .param("hold", id.value())
                .param("kind", kind.name())
                .query(SaleRows::row)
                .optional();
    }

    private static Row row(ResultSet rs, int rowNum) throws SQLException {
        return new Row(
                new HoldId(Objects.requireNonNull(rs.getObject("hold_id", UUID.class))),
                Objects.requireNonNull(rs.getObject("holder_id", UUID.class)),
                rs.getObject("event_id", UUID.class),
                rs.getString("section"),
                rs.getInt("quantity"),
                rs.getObject("resource_id", UUID.class),
                Money.of(
                        Objects.requireNonNull(rs.getBigDecimal("price_amount")),
                        Objects.requireNonNull(rs.getString("price_currency"))),
                Objects.requireNonNull(rs.getString("sold_by")),
                Objects.requireNonNull(rs.getObject("sold_at", OffsetDateTime.class))
                        .toInstant());
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
