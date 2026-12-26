package com.reservation.saga.adapter.out.persistence;

import com.reservation.saga.application.port.out.SagaRepository;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Saga'lar {@code saga} tablosunda (V1, iptal V2), geçişleri {@code saga_step}'te. Ayırma üç sütunda: türü, hedefi (etkinlik ya
 * da kaynak), bölümü (yalnızca adetli ayırmada) ve tutmanın kimliği.
 */
@Repository
class JdbcSagaRepository implements SagaRepository {

    private static final String COLUMNS = """
            id, booking_id, request_key, status, customer_id, provider_id, amount, currency, method, allocation_kind,
            target_id, section, hold_id, payment_id, failure, cancellation, attempts, deadline, version, created_at,
            updated_at""";

    /** Süren adımlar (V2'nin kısmi indeksiyle aynı liste). */
    private static final String ACTIVE =
            "status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING', 'RELEASING_SALE', 'REFUNDING_CANCELLATION')";

    private final JdbcClient jdbc;

    JdbcSagaRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insert(Saga saga) {
        BookingSnapshot booking = saga.booking();
        Allocation allocation = booking.allocation();
        // Hedefsiz on conflict: hem anahtarın hem etkin saga'nın tekil indeksi satırı yazdırmaz.
        return jdbc.sql("insert into saga (" + COLUMNS + """
                        ) values (:id, :booking, :requestKey, :status, :customer, :provider, :amount, :currency, :method,
                                  :kind, :target, :section, :hold, :payment, :failure, :cancellation, :attempts,
                                  :deadline, :version, :createdAt, :updatedAt)
                        on conflict do nothing""")
                        .param("id", saga.id())
                        .param("booking", booking.bookingId())
                        .param("requestKey", booking.requestKey())
                        .param("status", saga.status().name())
                        .param("customer", booking.customerId())
                        .param("provider", booking.providerId())
                        .param("amount", booking.amount())
                        .param("currency", booking.currency())
                        .param("method", booking.method())
                        .param("kind", kind(allocation))
                        .param("target", target(allocation))
                        .param(
                                "section",
                                allocation instanceof Allocation.Quantity quantity ? quantity.section() : null)
                        .param("hold", allocation.holdId())
                        .param("payment", saga.paymentId())
                        .param("failure", saga.failure())
                        .param("cancellation", saga.cancellation())
                        .param("attempts", saga.attempts())
                        .param("deadline", utc(saga.deadline()))
                        .param("version", saga.version())
                        .param("createdAt", utc(saga.createdAt()))
                        .param("updatedAt", utc(saga.updatedAt()))
                        .update()
                == 1;
    }

    @Override
    public Optional<Saga> findActive(UUID bookingId) {
        return jdbc.sql("select " + COLUMNS + " from saga where booking_id = :booking and " + ACTIVE)
                .param("booking", bookingId)
                .query(JdbcSagaRepository::saga)
                .optional();
    }

    @Override
    public boolean update(Saga next, int expectedVersion) {
        return jdbc.sql("""
                        update saga
                           set status = :status, payment_id = :payment, failure = :failure, attempts = :attempts,
                               deadline = :deadline, version = :version, updated_at = :updatedAt
                         where id = :id and version = :expected""")
                        .param("status", next.status().name())
                        .param("payment", next.paymentId())
                        .param("failure", next.failure())
                        .param("attempts", next.attempts())
                        .param("deadline", utc(next.deadline()))
                        .param("version", next.version())
                        .param("updatedAt", utc(next.updatedAt()))
                        .param("id", next.id())
                        .param("expected", expectedVersion)
                        .update()
                == 1;
    }

    @Override
    public List<Saga> findOverdue(Instant now, int limit) {
        return jdbc.sql("select " + COLUMNS
                        + " from saga where deadline is not null and deadline < :now order by deadline limit :limit")
                .param("now", utc(now))
                .param("limit", limit)
                .query(JdbcSagaRepository::saga)
                .list();
    }

    @Override
    public void recordStep(Saga saga, @Nullable SagaStatus from, String command, Instant at) {
        jdbc.sql("""
                        insert into saga_step (saga_id, from_status, to_status, command, attempts, at)
                        values (:saga, :from, :to, :command, :attempts, :at)""")
                .param("saga", saga.id())
                .param("from", from == null ? null : from.name())
                .param("to", saga.status().name())
                .param("command", command)
                .param("attempts", saga.attempts())
                .param("at", utc(at))
                .update();
    }

    private static Saga saga(ResultSet row, int rowNumber) throws SQLException {
        BookingSnapshot booking = new BookingSnapshot(
                row.getObject("booking_id", UUID.class),
                row.getObject("customer_id", UUID.class),
                row.getObject("provider_id", UUID.class),
                row.getBigDecimal("amount"),
                row.getString("currency"),
                row.getString("method"),
                row.getString("request_key"),
                allocation(row));
        return new Saga(
                row.getObject("id", UUID.class),
                booking,
                SagaStatus.valueOf(row.getString("status")),
                row.getObject("payment_id", UUID.class),
                row.getString("failure"),
                row.getString("cancellation"),
                row.getInt("attempts"),
                instant(row.getObject("deadline", OffsetDateTime.class)),
                row.getInt("version"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static Allocation allocation(ResultSet row) throws SQLException {
        UUID target = row.getObject("target_id", UUID.class);
        UUID hold = row.getObject("hold_id", UUID.class);
        return switch (row.getString("allocation_kind")) {
            case "SLOT" -> new Allocation.Slot(target, hold);
            case "QUANTITY" -> new Allocation.Quantity(target, row.getString("section"), hold);
            default -> new Allocation.Range(target, hold);
        };
    }

    private static String kind(Allocation allocation) {
        return switch (allocation) {
            case Allocation.Slot _ -> "SLOT";
            case Allocation.Quantity _ -> "QUANTITY";
            case Allocation.Range _ -> "RANGE";
        };
    }

    private static UUID target(Allocation allocation) {
        return switch (allocation) {
            case Allocation.Slot slot -> slot.eventId();
            case Allocation.Quantity quantity -> quantity.eventId();
            case Allocation.Range range -> range.resourceId();
        };
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant instant(@Nullable OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
