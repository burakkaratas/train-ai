package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.BookingAllocations;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link BookingAllocations} portunun PostgreSQL gerçekleştirimi: {@code booking_allocation} tablosu (ADR-0074), düz SQL
 * ile. Yazma {@code insert ... on conflict do nothing}: aynı olay iki kez gelirse ikincisi 0 satır yazar.
 */
@Repository
class JdbcBookingAllocations implements BookingAllocations {

    private final JdbcClient jdbc;
    private final Clock clock;

    JdbcBookingAllocations(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void save(BookingAllocation allocation) {
        Target target = allocation.target();
        jdbc.sql("""
                        insert into booking_allocation
                            (booking_id, kind, hold_id, holder_id, event_id, section, resource_id, recorded_at)
                        values (:booking, :kind, :hold, :holder, cast(:event as uuid), cast(:section as varchar),
                                cast(:resource as uuid), :recordedAt)
                        on conflict (booking_id) do nothing""")
                .param("booking", allocation.bookingId())
                .param("kind", kind(target))
                .param("hold", allocation.holdId().value())
                .param("holder", allocation.holderId())
                .param("event", event(target))
                .param(
                        "section",
                        target instanceof Target.Quantity quantity
                                ? quantity.section().value()
                                : null)
                .param(
                        "resource",
                        target instanceof Target.Range range ? range.resource().value() : null)
                .param("recordedAt", clock.instant().atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BookingAllocation> find(UUID bookingId) {
        return jdbc.sql("""
                        select booking_id, kind, hold_id, holder_id, event_id, section, resource_id
                          from booking_allocation where booking_id = :booking""")
                .param("booking", bookingId)
                .query(JdbcBookingAllocations::allocation)
                .optional();
    }

    private static String kind(Target target) {
        return switch (target) {
            case Target.Slot _ -> "SLOT";
            case Target.Quantity _ -> "QUANTITY";
            case Target.Range _ -> "RANGE";
        };
    }

    private static @Nullable UUID event(Target target) {
        return switch (target) {
            case Target.Slot slot -> slot.event().value();
            case Target.Quantity quantity -> quantity.event().value();
            case Target.Range _ -> null;
        };
    }

    private static BookingAllocation allocation(ResultSet rs, int row) throws SQLException {
        String kind = Objects.requireNonNull(rs.getString("kind"));
        Target target = switch (kind) {
            case "SLOT" -> new Target.Slot(new EventId(required(rs, "event_id")));
            case "QUANTITY" ->
                new Target.Quantity(
                        new EventId(required(rs, "event_id")),
                        new SectionCode(Objects.requireNonNull(rs.getString("section"))));
            case "RANGE" -> new Target.Range(new ResourceId(required(rs, "resource_id")));
            // Tablonun kısıtı başka bir türe izin vermez.
            default -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
        return new BookingAllocation(
                required(rs, "booking_id"), required(rs, "holder_id"), new HoldId(required(rs, "hold_id")), target);
    }

    private static UUID required(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, UUID.class));
    }
}
