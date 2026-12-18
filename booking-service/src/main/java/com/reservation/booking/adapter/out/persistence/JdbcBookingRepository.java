package com.reservation.booking.adapter.out.persistence;

import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.HoldKind;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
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
 * {@link BookingRepository} portunun PostgreSQL gerçekleştirimi: {@code booking} tablosu, düz SQL ile (ADR-0046).
 *
 * <p><b>Neden JPA değil?</b> Yazma tek bir {@code insert ... on conflict (hold_id) do nothing}: aynı tutmanın iki
 * isteğinden biri yazar, öbürü 0 satır görür. JPA'da aynı iş kısıt ihlaliyle ({@code DataIntegrityViolationException})
 * öğrenilirdi; ihlal işlemi bozar, akış hatayla yönetilirdi. Ödeme (ADR-0047) satırı bir kez değiştirir: koşullu
 * {@code update ... where status = 'PENDING_PAYMENT'}, yarışı yine satır sayısıyla öğrenir; JPA'ya geçmek için
 * neden yok.
 */
@Repository
class JdbcBookingRepository implements BookingRepository {

    private static final String COLUMNS = """
            id, customer_id, kind, hold_id, event_id, section, resource_id, price_amount, price_currency, status,
            expires_at, created_at, payment_id""";

    private final JdbcClient jdbc;

    JdbcBookingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insert(Booking booking) {
        return jdbc.sql("insert into booking (" + COLUMNS + """
                        ) values (:id, :customer, :kind, :hold, :event, :section, :resource, :amount, :currency,
                                  :status, :expiresAt, :createdAt, :payment)
                        on conflict (hold_id) do nothing""")
                        .param("id", booking.id().value())
                        .param("customer", booking.customerId())
                        .param("kind", booking.hold().kind().name())
                        .param("hold", booking.hold().holdId())
                        .param("event", eventId(booking.hold()))
                        .param("section", section(booking.hold()))
                        .param("resource", resourceId(booking.hold()))
                        .param("amount", booking.price().amount())
                        .param("currency", booking.price().currency().getCurrencyCode())
                        .param("status", booking.status().name())
                        .param("expiresAt", utc(booking.expiresAt()))
                        .param("createdAt", utc(booking.createdAt()))
                        .param("payment", booking.paymentId())
                        .update()
                == 1;
    }

    @Override
    public boolean update(Booking paid) {
        return jdbc.sql("""
                        update booking set status = :status, payment_id = :payment
                         where id = :id and status = 'PENDING_PAYMENT'""")
                        .param("status", paid.status().name())
                        .param("payment", paid.paymentId())
                        .param("id", paid.id().value())
                        .update()
                == 1;
    }

    @Override
    public Optional<Booking> findById(BookingId id) {
        return jdbc.sql("select " + COLUMNS + " from booking where id = :id")
                .param("id", id.value())
                .query(JdbcBookingRepository::booking)
                .optional();
    }

    @Override
    public Optional<Booking> findByHold(UUID holdId) {
        return jdbc.sql("select " + COLUMNS + " from booking where hold_id = :hold")
                .param("hold", holdId)
                .query(JdbcBookingRepository::booking)
                .optional();
    }

    @Override
    public List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit) {
        return jdbc.sql("select " + COLUMNS + """
                         from booking
                        where customer_id = :customer and (cast(:after as uuid) is null or id > :after)
                        order by id
                        limit :limit""")
                .param("customer", customerId)
                .param("after", after == null ? null : after.value())
                .param("limit", limit)
                .query(JdbcBookingRepository::booking)
                .list();
    }

    private static @Nullable UUID eventId(HoldRef hold) {
        return switch (hold) {
            case HoldRef.Slot slot -> slot.eventId();
            case HoldRef.Quantity quantity -> quantity.eventId();
            case HoldRef.Range range -> null;
        };
    }

    private static @Nullable String section(HoldRef hold) {
        return hold instanceof HoldRef.Quantity quantity ? quantity.section() : null;
    }

    private static @Nullable UUID resourceId(HoldRef hold) {
        return hold instanceof HoldRef.Range range ? range.resourceId() : null;
    }

    private static Booking booking(ResultSet rs, int row) throws SQLException {
        UUID holdId = Objects.requireNonNull(rs.getObject("hold_id", UUID.class));
        return new Booking(
                new BookingId(Objects.requireNonNull(rs.getObject("id", UUID.class))),
                Objects.requireNonNull(rs.getObject("customer_id", UUID.class)),
                HoldRef.of(
                        HoldKind.valueOf(Objects.requireNonNull(rs.getString("kind"))),
                        holdId,
                        rs.getObject("event_id", UUID.class),
                        rs.getString("section"),
                        rs.getObject("resource_id", UUID.class)),
                Money.of(
                        Objects.requireNonNull(rs.getBigDecimal("price_amount")),
                        Objects.requireNonNull(rs.getString("price_currency"))),
                BookingStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
                instant(rs, "expires_at"),
                instant(rs, "created_at"),
                rs.getObject("payment_id", UUID.class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class))
                .toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
