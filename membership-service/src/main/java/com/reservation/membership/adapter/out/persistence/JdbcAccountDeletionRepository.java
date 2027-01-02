package com.reservation.membership.adapter.out.persistence;

import com.reservation.membership.application.port.out.AccountDeletionRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@link AccountDeletionRepository} portunun PostgreSQL gerçekleştirimi (V6). */
@Repository
class JdbcAccountDeletionRepository implements AccountDeletionRepository {

    private static final String CUSTOMER = "customer";

    private final JdbcClient jdbc;

    JdbcAccountDeletionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Kilitlenecek satır henüz yok: danışma kilidi. Özetleri çakışan iki müşteri yalnızca birbirini bekler. */
    @Override
    public void lock(UUID customerId) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended('account:' || :customer, 0))")
                .param(CUSTOMER, customerId.toString())
                .query((_, _) -> true)
                .single();
    }

    @Override
    public void request(UUID customerId, Instant now) {
        jdbc.sql("""
                        insert into account_deletion (customer_id, requested_at, next_attempt_at)
                        values (:customer, :now, :now) on conflict (customer_id) do nothing""").param(CUSTOMER, customerId).param("now", utc(now)).update();
    }

    @Override
    public boolean isRequested(UUID customerId) {
        return jdbc.sql("select exists (select 1 from account_deletion where customer_id = :customer)")
                .param(CUSTOMER, customerId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public List<UUID> findDue(Instant now, int limit) {
        return jdbc.sql("""
                        select customer_id from account_deletion
                         where next_attempt_at <= :now order by next_attempt_at limit :limit""")
                .param("now", utc(now))
                .param("limit", limit)
                .query((rs, _) -> Objects.requireNonNull(rs.getObject("customer_id", UUID.class)))
                .list();
    }

    @Override
    public void postpone(UUID customerId, Instant nextAttemptAt) {
        jdbc.sql("""
                        update account_deletion set next_attempt_at = :next
                         where customer_id = :customer and completed_at is null""")
                .param(CUSTOMER, customerId)
                .param("next", utc(nextAttemptAt))
                .update();
    }

    @Override
    public void complete(UUID customerId, Instant now) {
        jdbc.sql("""
                        update account_deletion set next_attempt_at = null, completed_at = :now
                         where customer_id = :customer and completed_at is null""").param(CUSTOMER, customerId).param("now", utc(now)).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
