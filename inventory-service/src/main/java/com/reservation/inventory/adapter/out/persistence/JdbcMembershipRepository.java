package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.MembershipRepository;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.ProviderId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link MembershipRepository}, {@code membership} tablosu (ADR-0105). */
@Repository
class JdbcMembershipRepository implements MembershipRepository {

    private final JdbcClient jdbc;

    JdbcMembershipRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Biten ile yenisi bir an birlikte geçerli olabilir: en geç biten kazanır. */
    @Override
    @Transactional(readOnly = true)
    public Optional<Membership> findValid(UUID customer, ProviderId provider, Instant now) {
        return jdbc.sql("""
                        select id, customer_id, provider_id, version, discount_percent, early_access_hours,
                               max_open_holds, valid_until
                        from membership
                        where customer_id = :customer and provider_id = :provider and valid_until > :now
                        order by valid_until desc
                        limit 1""")
                .param("customer", customer)
                .param("provider", provider.value())
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(JdbcMembershipRepository::membership)
                .optional();
    }

    /** Sürüm koşulu yazmanın içinde: iki kopya aynı üyeliği aynı anda işlese de eski sürüm yenisini ezemez. */
    @Override
    @Transactional
    public boolean saveIfNewer(Membership membership) {
        MemberBenefits benefits = membership.benefits();
        return jdbc.sql("""
                        insert into membership (id, customer_id, provider_id, version, discount_percent,
                                                early_access_hours, max_open_holds, valid_until)
                        values (:id, :customer, :provider, :version, :discount, :earlyAccess, :maxOpenHolds, :until)
                        on conflict (id) do update
                        set version = excluded.version,
                            discount_percent = excluded.discount_percent,
                            early_access_hours = excluded.early_access_hours,
                            max_open_holds = excluded.max_open_holds,
                            valid_until = excluded.valid_until
                        where membership.version < excluded.version""")
                        .param("id", membership.id())
                        .param("customer", membership.customerId())
                        .param("provider", membership.providerId().value())
                        .param("version", membership.version())
                        .param("discount", benefits.discountPercent())
                        .param("earlyAccess", benefits.earlyAccess().toHours())
                        .param("maxOpenHolds", benefits.maxOpenHolds())
                        .param("until", membership.validUntil().atOffset(ZoneOffset.UTC))
                        .update()
                == 1;
    }

    @Override
    @Transactional
    public void delete(UUID membership) {
        jdbc.sql("delete from membership where id = :id")
                .param("id", membership)
                .update();
    }

    private static Membership membership(ResultSet rs, int rowNum) throws SQLException {
        return new Membership(
                Objects.requireNonNull(rs.getObject("id", UUID.class)),
                Objects.requireNonNull(rs.getObject("customer_id", UUID.class)),
                new ProviderId(Objects.requireNonNull(rs.getObject("provider_id", UUID.class))),
                rs.getLong("version"),
                new MemberBenefits(
                        rs.getInt("discount_percent"),
                        Duration.ofHours(rs.getInt("early_access_hours")),
                        rs.getObject("max_open_holds", Integer.class)),
                Objects.requireNonNull(rs.getObject("valid_until", OffsetDateTime.class))
                        .toInstant());
    }
}
