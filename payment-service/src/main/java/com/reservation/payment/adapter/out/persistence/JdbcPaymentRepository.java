package com.reservation.payment.adapter.out.persistence;

import com.reservation.payment.application.port.out.PaymentRepository;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.payment.domain.StatusTotal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@link PaymentRepository} portunun PostgreSQL gerçekleştirimi: {@code payment} tablosu, düz SQL ile (ADR-0047).
 *
 * <p>Konu (ADR-0104) iki sütun grubunda: {@code booking_id} ya da {@code membership_id} ve {@code membership_period};
 * tablodaki {@code CHECK} tam birini ister.
 *
 * <p>booking'deki gibi (ADR-0046) JPA değil: yazma {@code insert ... on conflict do nothing}, güncelleme koşullu
 * {@code update ... where status = :expected and version = :önceki} (ADR-0082). İkisi de yarışı satır sayısıyla öğrenir,
 * kısıt ihlaliyle değil.
 */
@Repository
class JdbcPaymentRepository implements PaymentRepository {

    private static final String COLUMNS = """
            id, booking_id, membership_id, membership_period, request_key, customer_id, provider_id, amount, currency, method, status, decline_reason,
            provider_reference, created_at, updated_at, version""";

    /**
     * Hedefsiz {@code on conflict do nothing}: tekil indekslerin hiçbiri (konunun etkin ödemesi, isteğin anahtarı) satırı
     * yazdırmaz. Hedefli yazılsaydı öbür indeksin çakışması işlemi bozan bir hata olurdu.
     */
    private static final String INSERT = "insert into payment (" + COLUMNS + """
            ) values (:id, cast(:booking as uuid), cast(:membership as uuid), cast(:period as integer),
                      cast(:key as varchar), :customer, :provider, :amount, :currency, :method, :status, :reason,
                      :reference, :createdAt, :updatedAt, :version)
            on conflict do nothing""";

    /**
     * Günün sonuçlanmış rezervasyon ödemeleri (ADR-0087). Bekleyen ödemenin olayı yok, sayılmaz; üyelik ücreti okuma
     * modeline gitmez, sayılsaydı mutabakat her gün sapma bulurdu (ADR-0104). Günde bir koşan sorgu: tablo
     * {@code updated_at} üstünde indekssiz taranır (her güncellemede indeks bakımı ödenmesin).
     */
    static final String TOTALS_SETTLED_BETWEEN = """
            select status, currency, count(*) as payments, sum(amount) as amount
            from payment
            where booking_id is not null and status <> 'PENDING' and updated_at >= :from and updated_at < :to
            group by status, currency
            order by status, currency""";

    private final JdbcClient jdbc;

    JdbcPaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Payment> findByRequestKey(String requestKey) {
        return jdbc.sql("select " + COLUMNS + " from payment where request_key = :key")
                .param("key", requestKey)
                .query(JdbcPaymentRepository::payment)
                .optional();
    }

    @Override
    public boolean insert(Payment payment) {
        UUID booking = null;
        UUID membership = null;
        Integer period = null;
        switch (payment.subject()) {
            case PaymentSubject.Booking(UUID bookingId) -> booking = bookingId;
            case PaymentSubject.MembershipPeriod(UUID membershipId, int number) -> {
                membership = membershipId;
                period = number;
            }
        }
        return jdbc.sql(INSERT)
                        .param("id", payment.id().value())
                        .param("booking", booking)
                        .param("membership", membership)
                        .param("period", period)
                        .param("key", payment.requestKey())
                        .param("customer", payment.customerId())
                        .param("provider", payment.providerId())
                        .param("amount", payment.amount().amount())
                        .param("currency", payment.amount().currency().getCurrencyCode())
                        .param("method", payment.method())
                        .param("status", payment.status().name())
                        .param("reason", payment.declineReason())
                        .param("reference", payment.providerReference())
                        .param("createdAt", utc(payment.createdAt()))
                        .param("updatedAt", utc(payment.updatedAt()))
                        .param("version", payment.version())
                        .update()
                == 1;
    }

    @Override
    public boolean update(Payment next, PaymentStatus expected) {
        return jdbc.sql("""
                        update payment
                           set status = :status, decline_reason = :reason, provider_reference = :reference,
                               updated_at = :updatedAt, version = :version
                         where id = :id and status = :expected and version = :previous""")
                        .param("status", next.status().name())
                        .param("reason", next.declineReason())
                        .param("reference", next.providerReference())
                        .param("updatedAt", utc(next.updatedAt()))
                        .param("id", next.id().value())
                        .param("expected", expected.name())
                        .param("version", next.version())
                        .param("previous", next.version() - 1)
                        .update()
                == 1;
    }

    @Override
    public Optional<Payment> findById(PaymentId id) {
        return jdbc.sql("select " + COLUMNS + " from payment where id = :id")
                .param("id", id.value())
                .query(JdbcPaymentRepository::payment)
                .optional();
    }

    @Override
    public List<Payment> findByBooking(UUID bookingId) {
        return jdbc.sql("select " + COLUMNS + " from payment where booking_id = :booking order by created_at, id")
                .param("booking", bookingId)
                .query(JdbcPaymentRepository::payment)
                .list();
    }

    @Override
    public List<StatusTotal> totalsSettledBetween(Instant from, Instant to) {
        return jdbc.sql(TOTALS_SETTLED_BETWEEN)
                .param("from", utc(from))
                .param("to", utc(to))
                .query((rs, _) -> new StatusTotal(
                        PaymentStatus.valueOf(rs.getString("status")),
                        rs.getString("currency"),
                        rs.getLong("payments"),
                        rs.getBigDecimal("amount")))
                .list();
    }

    @Override
    public List<Payment> findPendingCreatedBefore(Instant cutoff, int limit) {
        return jdbc.sql(
                        "select " + COLUMNS
                                + " from payment where status = 'PENDING' and created_at < :cutoff order by created_at limit :limit")
                .param("cutoff", utc(cutoff))
                .param("limit", limit)
                .query(JdbcPaymentRepository::payment)
                .list();
    }

    private static Payment payment(ResultSet rs, int row) throws SQLException {
        return new Payment(
                new PaymentId(Objects.requireNonNull(rs.getObject("id", UUID.class))),
                subject(rs),
                Objects.requireNonNull(rs.getObject("customer_id", UUID.class)),
                Objects.requireNonNull(rs.getObject("provider_id", UUID.class)),
                Money.of(
                        Objects.requireNonNull(rs.getBigDecimal("amount")),
                        Objects.requireNonNull(rs.getString("currency"))),
                Objects.requireNonNull(rs.getString("method")),
                rs.getString("request_key"),
                PaymentStatus.valueOf(Objects.requireNonNull(rs.getString("status"))),
                rs.getString("decline_reason"),
                rs.getString("provider_reference"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                rs.getLong("version"));
    }

    private static PaymentSubject subject(ResultSet rs) throws SQLException {
        UUID booking = rs.getObject("booking_id", UUID.class);
        if (booking != null) {
            return new PaymentSubject.Booking(booking);
        }
        return new PaymentSubject.MembershipPeriod(
                Objects.requireNonNull(rs.getObject("membership_id", UUID.class)), rs.getInt("membership_period"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return Objects.requireNonNull(rs.getObject(column, OffsetDateTime.class))
                .toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
