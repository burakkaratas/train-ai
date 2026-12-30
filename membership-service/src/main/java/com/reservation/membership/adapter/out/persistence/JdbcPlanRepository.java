package com.reservation.membership.adapter.out.persistence;

import com.reservation.membership.application.port.out.PlanRepository;
import com.reservation.membership.domain.Money;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.PlanVersion;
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

/**
 * {@link PlanRepository} portunun PostgreSQL gerçekleştirimi, düz SQL ile (ADR-0046, ADR-0047'deki gibi).
 *
 * <p>Yürürlükteki sürüm ayrı bir sütunda tutulmaz: numarası en büyük olan. Her plan için {@code plan_version}'ın birincil
 * anahtarının sonundan tek satır okunur ({@code lateral ... limit 1}).
 */
@Repository
class JdbcPlanRepository implements PlanRepository {

    private static final String SELECT = """
            select p.id, p.provider_id, p.name, p.created_at, p.closed_at, p.revision,
                   v.number, v.price_amount, v.price_currency, v.period_months, v.discount_percent,
                   v.early_access_hours, v.max_open_holds, v.published_at
              from plan p
              join lateral (select * from plan_version where plan_id = p.id order by number desc limit 1) v on true
            """;

    private static final String FIND = SELECT + " where p.id = :id";

    static final String OPEN_FIRST = SELECT + " where p.closed_at is null order by p.id limit :limit";

    static final String OPEN_AFTER =
            SELECT + " where p.closed_at is null and p.id > :cursor order by p.id limit :limit";

    static final String OPEN_OF_PROVIDER_FIRST =
            SELECT + " where p.provider_id = :provider and p.closed_at is null order by p.id limit :limit";

    static final String OPEN_OF_PROVIDER_AFTER = SELECT
            + " where p.provider_id = :provider and p.closed_at is null and p.id > :cursor order by p.id limit :limit";

    static final String OWNED_FIRST = SELECT + " where p.provider_id = :provider order by p.id desc limit :limit";

    static final String OWNED_BEFORE =
            SELECT + " where p.provider_id = :provider and p.id < :cursor order by p.id desc limit :limit";

    private static final String VERSIONS_FIRST =
            "select * from plan_version where plan_id = :id order by number desc limit :limit";

    private static final String VERSIONS_BEFORE =
            "select * from plan_version where plan_id = :id and number < :before order by number desc limit :limit";

    private final JdbcClient jdbc;

    JdbcPlanRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(Plan plan) {
        jdbc.sql("""
                        insert into plan (id, provider_id, name, created_at, closed_at, revision)
                        values (:id, :provider, :name, :createdAt, null, :revision)""")
                .param("id", plan.id().value())
                .param("provider", plan.providerId().value())
                .param("name", plan.name())
                .param("createdAt", utc(plan.createdAt()))
                .param("revision", plan.revision())
                .update();
        insertVersion(plan);
    }

    @Override
    public void addVersion(Plan plan) {
        update(plan);
        insertVersion(plan);
    }

    @Override
    public void update(Plan plan) {
        Instant closedAt = plan.closedAt();
        jdbc.sql("update plan set closed_at = cast(:closedAt as timestamptz), revision = :revision where id = :id")
                .param("closedAt", closedAt == null ? null : utc(closedAt))
                .param("revision", plan.revision())
                .param("id", plan.id().value())
                .update();
    }

    private void insertVersion(Plan plan) {
        PlanVersion version = plan.current();
        PlanTerms terms = version.terms();
        jdbc.sql("""
                        insert into plan_version (plan_id, number, price_amount, price_currency, period_months,
                                                  discount_percent, early_access_hours, max_open_holds, published_at)
                        values (:plan, :number, :amount, :currency, :months, :discount, :earlyAccess,
                                cast(:maxOpenHolds as integer), :publishedAt)""")
                .param("plan", plan.id().value())
                .param("number", version.number())
                .param("amount", terms.price().amount())
                .param("currency", terms.price().currency().getCurrencyCode())
                .param("months", terms.periodMonths())
                .param("discount", terms.discountPercent())
                .param("earlyAccess", terms.earlyAccessHours())
                .param("maxOpenHolds", terms.maxOpenHolds())
                .param("publishedAt", utc(version.publishedAt()))
                .update();
    }

    @Override
    public Optional<Plan> findById(PlanId id) {
        return jdbc.sql(FIND)
                .param("id", id.value())
                .query(JdbcPlanRepository::plan)
                .optional();
    }

    /**
     * Önce kilit, sonra okuma, iki ayrı sorguyla. Tek sorguda ({@code ... for update of p}) kilidi bekleyen istek, planın
     * güncel satırını ama sorgunun başındaki eski sürümü görür; ayrı sorgu kilitten sonraki hâli okur.
     */
    @Override
    public Optional<Plan> findForUpdate(PlanId id) {
        jdbc.sql("select id from plan where id = :id for update")
                .param("id", id.value())
                .query(UUID.class)
                .optional();
        return findById(id);
    }

    @Override
    public List<Plan> findOpenAfter(@Nullable ProviderId provider, @Nullable PlanId after, int limit) {
        if (provider == null) {
            return page(after == null ? OPEN_FIRST : OPEN_AFTER, null, after, limit);
        }
        return page(after == null ? OPEN_OF_PROVIDER_FIRST : OPEN_OF_PROVIDER_AFTER, provider, after, limit);
    }

    @Override
    public List<Plan> findOwnedBefore(ProviderId provider, @Nullable PlanId before, int limit) {
        return page(before == null ? OWNED_FIRST : OWNED_BEFORE, provider, before, limit);
    }

    /** Sorgu sabitlerden biri; çağıranın metni sorguya girmez. */
    private List<Plan> page(String sql, @Nullable ProviderId provider, @Nullable PlanId cursor, int limit) {
        JdbcClient.StatementSpec statement = jdbc.sql(sql).param("limit", limit);
        if (provider != null) {
            statement = statement.param("provider", provider.value());
        }
        if (cursor != null) {
            statement = statement.param("cursor", cursor.value());
        }
        return statement.query(JdbcPlanRepository::plan).list();
    }

    @Override
    public List<PlanVersion> findVersionsBefore(PlanId id, @Nullable Integer before, int limit) {
        JdbcClient.StatementSpec statement = jdbc.sql(before == null ? VERSIONS_FIRST : VERSIONS_BEFORE)
                .param("id", id.value())
                .param("limit", limit);
        if (before != null) {
            statement = statement.param("before", before);
        }
        return statement.query((rs, _) -> version(rs, "")).list();
    }

    private static Plan plan(ResultSet rs, int row) throws SQLException {
        OffsetDateTime closedAt = rs.getObject("closed_at", OffsetDateTime.class);
        return new Plan(
                new PlanId(Objects.requireNonNull(rs.getObject("id", UUID.class))),
                new ProviderId(Objects.requireNonNull(rs.getObject("provider_id", UUID.class))),
                Objects.requireNonNull(rs.getString("name")),
                version(rs, ""),
                instant(rs, "created_at"),
                closedAt == null ? null : closedAt.toInstant(),
                rs.getLong("revision"));
    }

    /** @param prefix sütun adlarının öneki: aynı satırda ikinci bir sürüm okunabilsin (üyeliğin yenileneceği sürüm) */
    static PlanVersion version(ResultSet rs, String prefix) throws SQLException {
        return new PlanVersion(
                rs.getInt(prefix + "number"),
                new PlanTerms(
                        Money.of(
                                Objects.requireNonNull(rs.getBigDecimal(prefix + "price_amount")),
                                Objects.requireNonNull(rs.getString(prefix + "price_currency"))),
                        rs.getInt(prefix + "period_months"),
                        rs.getInt(prefix + "discount_percent"),
                        rs.getInt(prefix + "early_access_hours"),
                        rs.getObject(prefix + "max_open_holds", Integer.class)),
                instant(rs, prefix + "published_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class))
                .toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
