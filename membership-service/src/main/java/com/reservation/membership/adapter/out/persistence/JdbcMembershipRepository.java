package com.reservation.membership.adapter.out.persistence;

import com.reservation.membership.application.port.out.MembershipRepository;
import com.reservation.membership.domain.Contact;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.MembershipStatus;
import com.reservation.membership.domain.PeriodPayment;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanVersion;
import com.reservation.membership.domain.ProviderId;
import com.reservation.membership.domain.Renewal;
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

/** {@link MembershipRepository} portunun PostgreSQL gerçekleştirimi (V2, V3). Koşullar planın sürümünden okunur. */
@Repository
class JdbcMembershipRepository implements MembershipRepository {

    private static final String SELECT = """
            select m.*, v.number, v.price_amount, v.price_currency, v.period_months, v.discount_percent,
                   v.early_access_hours, v.max_open_holds, v.published_at,
                   r.number as renewal_number, r.price_amount as renewal_price_amount,
                   r.price_currency as renewal_price_currency, r.period_months as renewal_period_months,
                   r.discount_percent as renewal_discount_percent, r.early_access_hours as renewal_early_access_hours,
                   r.max_open_holds as renewal_max_open_holds, r.published_at as renewal_published_at
              from membership m
              join plan_version v on v.plan_id = m.plan_id and v.number = m.plan_version
              left join plan_version r on r.plan_id = m.plan_id and r.number = m.renewal_version
            """;

    static final String OF_CUSTOMER_FIRST = SELECT + " where m.customer_id = :customer order by m.id desc limit :limit";

    static final String OF_CUSTOMER_BEFORE =
            SELECT + " where m.customer_id = :customer and m.id < :before order by m.id desc limit :limit";

    static final String OF_PLAN_FIRST =
            SELECT + " where m.plan_id = :plan and m.started_at is not null order by m.id desc limit :limit";

    static final String OF_PLAN_BEFORE = SELECT
            + " where m.plan_id = :plan and m.started_at is not null and m.id < :before order by m.id desc limit :limit";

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
                                                        cancel_requested_at, due_at, created_at, updated_at, revision,
                                                        contact_email, contact_locale)
                                values (:id, :customer, :provider, :plan, :planVersion, :status, :period, :attempt, :method,
                                        :failure, cast(:resendAt as timestamptz), :payBy, cast(:startedAt as timestamptz),
                                        cast(:validUntil as timestamptz), cast(:cancelRequestedAt as timestamptz),
                                        cast(:dueAt as timestamptz), :createdAt, :updatedAt, :revision,
                                        cast(:email as varchar), cast(:locale as varchar))
                                on conflict (customer_id, provider_id)
                                      where status in ('PENDING_PAYMENT', 'ACTIVE', 'PAST_DUE') do nothing"""), membership)
                        .param("customer", membership.customerId())
                        .param("provider", membership.providerId().value())
                        .param("plan", membership.planId().value())
                        .param("email", membership.contact().email())
                        .param("locale", membership.contact().locale())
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
                               payment_retry_at = cast(:retryAt as timestamptz), pay_by = :payBy,
                               remind_at = cast(:remindAt as timestamptz), renewal_version = cast(:renewalVersion as integer),
                               started_at = cast(:startedAt as timestamptz), valid_until = cast(:validUntil as timestamptz),
                               cancel_requested_at = cast(:cancelRequestedAt as timestamptz),
                               due_at = cast(:dueAt as timestamptz), updated_at = :updatedAt, revision = :revision
                         where id = :id"""), membership).update();
    }

    /** İki yazmanın ortak parametreleri: üyeliğin değişen hâli. */
    private static JdbcClient.StatementSpec state(JdbcClient.StatementSpec statement, Membership membership) {
        PeriodPayment payment = membership.payment();
        PlanVersion renewal = membership.renewal().version();
        return statement
                .param("id", membership.id().value())
                .param("planVersion", membership.version().number())
                .param("status", membership.status().name())
                .param("period", membership.period())
                .param("attempt", payment.attempt())
                .param("method", payment.method())
                .param("failure", payment.failure())
                .param("resendAt", utc(payment.resendAt()))
                .param("retryAt", utc(payment.retryAt()))
                .param("payBy", utc(membership.payBy()))
                .param("remindAt", utc(membership.renewal().remindAt()))
                .param("renewalVersion", renewal == null ? null : renewal.number())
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
        return page(
                jdbc.sql(before == null ? OF_CUSTOMER_FIRST : OF_CUSTOMER_BEFORE)
                        .param("customer", customerId),
                before,
                limit);
    }

    @Override
    public List<Membership> findByPlan(PlanId planId, @Nullable MembershipId before, int limit) {
        return page(
                jdbc.sql(before == null ? OF_PLAN_FIRST : OF_PLAN_BEFORE).param("plan", planId.value()), before, limit);
    }

    private static List<Membership> page(JdbcClient.StatementSpec statement, @Nullable MembershipId before, int limit) {
        statement = statement.param("limit", limit);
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

    private static Membership membership(ResultSet rs, int rowNum) throws SQLException {
        return new Membership(
                new MembershipId(uuid(rs, "id")),
                uuid(rs, "customer_id"),
                new Contact(rs.getString("contact_email"), rs.getString("contact_locale")),
                new ProviderId(uuid(rs, "provider_id")),
                new PlanId(uuid(rs, "plan_id")),
                JdbcPlanRepository.version(rs, ""),
                MembershipStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
                rs.getInt("period"),
                new PeriodPayment(
                        rs.getInt("payment_attempt"),
                        Objects.requireNonNull(rs.getString("payment_method")),
                        instant(rs, "payment_resend_at"),
                        rs.getString("payment_failure"),
                        instant(rs, "payment_retry_at")),
                Objects.requireNonNull(instant(rs, "pay_by")),
                instant(rs, "started_at"),
                instant(rs, "valid_until"),
                new Renewal(
                        instant(rs, "remind_at"),
                        rs.getObject("renewal_version") == null ? null : JdbcPlanRepository.version(rs, "renewal_")),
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
