package com.reservation.membership.adapter.out.persistence;

import com.reservation.membership.application.port.out.MembershipRepository;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipStatus;
import com.reservation.membership.domain.PeriodPayment;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.ProviderId;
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

/** {@link MembershipRepository} portunun PostgreSQL gerçekleştirimi (V2). Koşullar planın sürümünden okunur. */
@Repository
class JdbcMembershipRepository implements MembershipRepository {

    private static final String SELECT = """
            select m.*, v.number, v.price_amount, v.price_currency, v.period_months, v.discount_percent,
                   v.early_access_hours, v.max_open_holds, v.published_at
              from membership m
              join plan_version v on v.plan_id = m.plan_id and v.number = m.plan_version
            """;

    static final String OF_CUSTOMER_FIRST = SELECT + " where m.customer_id = :customer order by m.id desc limit :limit";

    static final String OF_CUSTOMER_BEFORE =
            SELECT + " where m.customer_id = :customer and m.id < :before order by m.id desc limit :limit";

    static final String DUE = "select id from membership where due_at <= :now order by due_at limit :limit";

    private final JdbcClient jdbc;

    JdbcMembershipRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean add(Membership membership) {
        return state(jdbc.sql("""
                                insert into membership (id, customer_id, provider_id, plan_id, plan_version, status, period,
                                                        payment_attempt, payment_method, payment_failure,
                                                        payment_resend_at, pay_by, started_at, valid_until,
                                                        cancel_requested_at, due_at, created_at, updated_at, revision)
                                values (:id, :customer, :provider, :plan, :planVersion, :status, :period, :attempt, :method,
                                        :failure, cast(:resendAt as timestamptz), :payBy, cast(:startedAt as timestamptz),
                                        cast(:validUntil as timestamptz), cast(:cancelRequestedAt as timestamptz),
                                        cast(:dueAt as timestamptz), :createdAt, :updatedAt, :revision)
                                on conflict (customer_id, provider_id)
                                      where status in ('PENDING_PAYMENT', 'ACTIVE', 'PAST_DUE') do nothing"""), membership)
                        .param("customer", membership.customerId())
                        .param("provider", membership.providerId().value())
                        .param("plan", membership.planId().value())
                        .param("payBy", utc(membership.payBy()))
                        .param("createdAt", utc(membership.createdAt()))
                        .update()
                == 1;
    }

    @Override
    public void update(Membership membership) {
        state(jdbc.sql("""
                        update membership
                           set plan_version = :planVersion, status = :status, period = :period, payment_attempt = :attempt,
                               payment_method = :method, payment_failure = :failure,
                               payment_resend_at = cast(:resendAt as timestamptz),
                               started_at = cast(:startedAt as timestamptz), valid_until = cast(:validUntil as timestamptz),
                               cancel_requested_at = cast(:cancelRequestedAt as timestamptz),
                               due_at = cast(:dueAt as timestamptz), updated_at = :updatedAt, revision = :revision
                         where id = :id"""), membership).update();
    }

    /** İki yazmanın ortak parametreleri: üyeliğin değişen hâli. */
    private static JdbcClient.StatementSpec state(JdbcClient.StatementSpec statement, Membership membership) {
        PeriodPayment payment = membership.payment();
        return statement
                .param("id", membership.id().value())
                .param("planVersion", membership.version().number())
                .param("status", membership.status().name())
                .param("period", membership.period())
                .param("attempt", payment.attempt())
                .param("method", payment.method())
                .param("failure", payment.failure())
                .param("resendAt", utc(payment.resendAt()))
                .param("startedAt", utc(membership.startedAt()))
                .param("validUntil", utc(membership.validUntil()))
                .param("cancelRequestedAt", utc(membership.cancelRequestedAt()))
                .param("dueAt", utc(membership.dueAt()))
                .param("updatedAt", utc(membership.updatedAt()))
                .param("revision", membership.revision());
    }

    @Override
    public Optional<Membership> findById(MembershipId id) {
        return jdbc.sql(SELECT + " where m.id = :id")
                .param("id", id.value())
                .query(JdbcMembershipRepository::membership)
                .optional();
    }

    /** Önce kilit, sonra ayrı bir okuma: tek sorguda, kilidi bekleyen planın eski sürümünü görebilirdi (ADR-0103). */
    @Override
    public Optional<Membership> findForUpdate(MembershipId id) {
        jdbc.sql("select id from membership where id = :id for update")
                .param("id", id.value())
                .query(UUID.class)
                .optional();
        return findById(id);
    }

    @Override
    public List<Membership> findByCustomer(UUID customerId, @Nullable MembershipId before, int limit) {
        JdbcClient.StatementSpec statement = jdbc.sql(before == null ? OF_CUSTOMER_FIRST : OF_CUSTOMER_BEFORE)
                .param("customer", customerId)
                .param("limit", limit);
        if (before != null) {
            statement = statement.param("before", before.value());
        }
        return statement.query(JdbcMembershipRepository::membership).list();
    }

    @Override
    public List<MembershipId> findDue(Instant now, int limit) {
        return jdbc.sql(DUE)
                .param("now", utc(now))
                .param("limit", limit)
                .query((rs, _) -> new MembershipId(Objects.requireNonNull(rs.getObject("id", UUID.class))))
                .list();
    }

    private static Membership membership(ResultSet rs, int row) throws SQLException {
        return new Membership(
                new MembershipId(uuid(rs, "id")),
                uuid(rs, "customer_id"),
                new ProviderId(uuid(rs, "provider_id")),
                new PlanId(uuid(rs, "plan_id")),
                JdbcPlanRepository.version(rs, row),
                MembershipStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
                rs.getInt("period"),
                new PeriodPayment(
                        rs.getInt("payment_attempt"),
                        Objects.requireNonNull(rs.getString("payment_method")),
                        instant(rs, "payment_resend_at"),
                        rs.getString("payment_failure")),
                Objects.requireNonNull(instant(rs, "pay_by")),
                instant(rs, "started_at"),
                instant(rs, "valid_until"),
                instant(rs, "cancel_requested_at"),
                Objects.requireNonNull(instant(rs, "created_at")),
                Objects.requireNonNull(instant(rs, "updated_at")),
                rs.getLong("revision"));
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, UUID.class));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
